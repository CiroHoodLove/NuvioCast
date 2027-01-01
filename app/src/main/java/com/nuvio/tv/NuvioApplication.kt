package com.nuvio.tv

import android.app.Activity
import android.app.ActivityManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.os.SystemClock
import androidx.work.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.NetworkFetcher
import coil3.network.okhttp.asNetworkClient
import com.nuvio.tv.core.image.CollectionCoverNetworkClient
import com.nuvio.tv.core.image.CustomPosterFallbackInterceptor
import com.nuvio.tv.core.image.PlaybackImageCache
import com.nuvio.tv.core.image.HardwareBitmapSettingInterceptor
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.gif.GifDecoder
import coil3.gif.AnimatedImageDecoder
import coil3.svg.SvgDecoder
import coil3.request.crossfade
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.bitmapFactoryMaxParallelism

import okio.Path.Companion.toOkioPath
import com.nuvio.tv.core.diagnostics.SentryInitializer
import com.nuvio.tv.core.image.StaleWhileRevalidateCacheStrategy
import com.nuvio.tv.core.runtime.PluginRuntimeHooks
import com.nuvio.tv.core.sync.androidtv.AndroidTvChannelSyncService
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.NoDelaySocketFactory
import com.nuvio.tv.core.network.imageConnectivityChecker
import com.nuvio.tv.core.player.LibassWorkerPolicy
import com.nuvio.tv.data.local.ImagePerformancePreferences
import com.nuvio.tv.data.local.SentrySettingsDataStore
import com.nuvio.tv.data.mediaserver.ServerUserStateProjection
import com.nuvio.tv.data.mediaserver.plex.PlexArtworkInterceptor
import com.nuvio.tv.data.mediaserver.plex.PlexArtworkSigner
import com.nuvio.tv.data.mediaserver.silo.SiloArtworkInterceptor
import com.nuvio.tv.data.mediaserver.silo.SiloArtworkRefresher
import com.nuvio.tv.data.repository.LibraryStatusAutomation
import com.nuvio.tv.data.simkl.SimklAnimeIdPreferenceHolder
import com.nuvio.tv.refresh.AppHealthGate
import com.nuvio.tv.refresh.RefreshScheduler
import com.nuvio.tv.ui.screens.home.HomeCatalogPrefetcher
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class NuvioApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {

    @Inject lateinit var sharingAuth: com.nuvio.tv.core.auth.AuthManager
    @Inject lateinit var androidTvChannelSyncService: Lazy<AndroidTvChannelSyncService>
    @Inject lateinit var sentrySettingsDataStore: SentrySettingsDataStore
    @Inject lateinit var imagePerformancePreferences: ImagePerformancePreferences
    @Inject lateinit var simklAnimeIdPreferenceHolder: SimklAnimeIdPreferenceHolder
    @Inject lateinit var serverUserStateProjection: Lazy<ServerUserStateProjection>
    @Inject lateinit var libraryStatusAutomation: Lazy<LibraryStatusAutomation>
    @Inject lateinit var onDemandAdultGuard: com.nuvio.tv.livetv.ondemand.OnDemandAdultGuard
    @Inject lateinit var plexArtworkSigner: Lazy<PlexArtworkSigner>
    @Inject lateinit var siloArtworkRefresher: Lazy<SiloArtworkRefresher>
    @Inject lateinit var homeCatalogPrefetcher: Lazy<HomeCatalogPrefetcher>

    private val appStartupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deferredServicesStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    // Refresh v2: WorkManager initialises on demand through this provider; its
    // androidx.startup initializer is removed in the manifest, so no WorkManager
    // work can start before the AppHealthGate opens.
    override val workManagerConfiguration: Configuration
        get() = RefreshScheduler.workManagerConfiguration()

    fun startDeferredServices() {
        if (BuildConfig.IS_IPTV_ONLY) return
        if (!deferredServicesStarted.compareAndSet(false, true)) return
        appStartupScope.launch {
            androidTvChannelSyncService.get().start()
        }
        appStartupScope.launch {
            libraryStatusAutomation.get().start()
        }
    }

    companion object {
        /**
         * Shared cookie jar for CloudStream extension HTTP requests.
         * Accessible so the player's OkHttpClient can share cookies
         * obtained during scraping (e.g., session tokens needed for playback).
         */
        val extensionCookieJar: CookieJar = object : CookieJar {
            private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val hostCookies = store[url.host] ?: return emptyList()
                synchronized(hostCookies) {
                    return hostCookies.filter { cookie ->
                        cookie.expiresAt > System.currentTimeMillis()
                    }
                }
            }

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val hostCookies = store.getOrPut(url.host) { mutableListOf() }
                synchronized(hostCookies) {
                    cookies.forEach { newCookie ->
                        hostCookies.removeAll { it.name == newCookie.name }
                        hostCookies.add(newCookie)
                    }
                }
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        LibassWorkerPolicy.apply(base)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        val process = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else {
            val manager = getSystemService(ActivityManager::class.java)
            manager?.runningAppProcesses?.firstOrNull { it.pid == android.os.Process.myPid() }?.processName
        }
        if (process == "$packageName:wireguard_sdk") {
            // Only the WireGuard service belongs in this process.
            super.onCreate()
            return
        }
        // Refresh v2 G1: the gate starts CLOSED at every process start. Atomic writes only.
        AppHealthGate.markProcessStart(SystemClock.elapsedRealtime())
        // Before super.onCreate(): Hilt creates injected services there, and the budget is read once.
        val sharingPrefs=getSharedPreferences("settings_sharing",MODE_PRIVATE)
        com.nuvio.tv.settings.sharing.SharingPolicy.install(sharingPrefs.getString(com.nuvio.tv.settings.sharing.SharingPolicy.KEY,null)) {
            // apply(): the write goes to disk off the main thread.
            sharingPrefs.edit().putString(com.nuvio.tv.settings.sharing.SharingPolicy.KEY,it).apply(); true
        }
        MemoryBudget.init(this)
        com.nuvio.tv.core.player.PlaybackDeviceSupport.init(this)
        super.onCreate()
        runCatching { com.nuvio.tv.livetv.sports.SportsLeagueLogos.installAsync(this) }
        runCatching { com.nuvio.tv.livetv.mui.MuiMemory.start() }
        // Read ahead on background threads, so no screen does it on the main thread or waits for it.
        runCatching { com.nuvio.tv.livetv.sports.SportsLogoResolver.warm(this) }
        runCatching {
            Thread({ runCatching { com.nuvio.tv.livetv.mui.MuiFlags.warm() } }, "flag-tables")
                .apply { priority = Thread.MIN_PRIORITY }
                .start()
        }
        com.nuvio.tv.settings.sharing.SharingPolicy.bindAccount(
            { sharingAuth.currentUserId.orEmpty() },
            { account -> sharingPrefs.getString(com.nuvio.tv.settings.sharing.SharingPolicy.KEY+"_"+account,null) },
            { account,value -> sharingPrefs.edit().putString(com.nuvio.tv.settings.sharing.SharingPolicy.KEY+"_"+account,value).apply(); true })
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()+kotlinx.coroutines.Dispatchers.IO).launch {
            sharingAuth.authState.collect { com.nuvio.tv.settings.sharing.SharingPolicy.ensureAccount() }
        }
        registerActivityLifecycleCallbacks(com.nuvio.tv.core.usenet.UsenetAppLifecycle())
        val startedActivities = java.util.concurrent.atomic.AtomicInteger(0)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // Refresh v2 G1: UI starting closes the gate and cancels any headless run.
                AppHealthGate.onUiStarting()
                if (activity is MainActivity && !BuildConfig.IS_IPTV_ONLY) {
                    appStartupScope.launch {
                        homeCatalogPrefetcher.get().startIfNeeded { profileId ->
                            // Opening on another page: Home's catalogues wait until that page has had the box to itself.
                            if (com.nuvio.tv.livetv.startup.StartPage.cachedRoute(this@NuvioApplication, profileId) != null) {
                                while (!com.nuvio.tv.livetv.startup.AppSettled.settledFor(afterMs = 20_000L, fallbackMs = 20_000L)) {
                                    kotlinx.coroutines.delay(1_000L)
                                }
                                com.nuvio.tv.livetv.data.BackgroundWork.awaitInputIdle(3_000L)
                            }
                        }
                    }
                    appStartupScope.launch { serverUserStateProjection.get().start() }
                }
            }
            override fun onActivityStarted(activity: Activity) {
                // Refresh v2: lifecycle events only set flags; they never start work.
                startedActivities.getAndIncrement()
            }
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                if (startedActivities.decrementAndGet() == 0) {
                    AppHealthGate.onUiStopped()
                }
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        SentryInitializer.start(this, sentrySettingsDataStore)
        PluginRuntimeHooks.onApplicationCreate(this)
        // Live TV fork: VPN progress lines go into the start-up report.
        com.nuvio.vpn.android.VpnPlaybackProtection.diagnostics =
            java.util.function.Consumer { line -> com.nuvio.tv.livetv.model.LiveTvLoadReport.add(line) }
        // ...and whether it's on and which profile (at start and whenever it changes).
        com.nuvio.tv.livetv.data.VpnReportLines.start()
        // ...and whether video is playing (the VPN only checks for a stall while something plays).
        com.nuvio.tv.livetv.data.VpnPlaybackSignal.start()
        // Live TV fork: let go of guide hours and pictures not on screen when memory runs short.
        com.nuvio.tv.livetv.data.MemoryPressure.start(this)
        // The DNS setting (Live TV settings), before any Live TV or player request.
        com.nuvio.tv.livetv.data.ForkDns.init(this)
        com.nuvio.tv.livetv.data.PerformanceModeController.init(this)
        // AndroidTvChannelSyncService and ServerUserStateProjection start deferred:
        // MainActivity calls startDeferredServices() on first resume, and the
        // activity callback above starts the projection when MainActivity is created.
        // Live TV fork: adult On Demand titles never stay in Continue watching.
        onDemandAdultGuard.start()
        // Load locale synchronously so it's available before Activity.attachBaseContext.
        // SharedPreferences reads are fast (cached in memory after first access).
        val tag = getSharedPreferences("app_locale", Context.MODE_PRIVATE)
            .getString("locale_tag", null)
        LocaleCache.localeTag = tag ?: ""
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Refresh v2 section 4: memory pressure cancels any running refresh cycle.
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            AppHealthGate.onTrimMemory()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun newImageLoader(context: android.content.Context): ImageLoader {
        val imageOkHttpClient by lazy {
            val imageDispatcher = okhttp3.Dispatcher().apply {
                // Prioritize performance: fewer image fetches in flight on a weak TV.
                maxRequests = if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 8 else 32
                maxRequestsPerHost = if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 4 else 16
            }
            OkHttpClient.Builder()
                .dispatcher(imageDispatcher)
                .dns(IPv4FirstDns())
                .socketFactory(NoDelaySocketFactory)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .addInterceptor(PlexArtworkInterceptor { if (::plexArtworkSigner.isInitialized) plexArtworkSigner.get() else null })
                .addNetworkInterceptor(PlexArtworkInterceptor.Token { if (::plexArtworkSigner.isInitialized) plexArtworkSigner.get() else null })
                .addInterceptor(SiloArtworkInterceptor({ if (::siloArtworkRefresher.isInitialized) siloArtworkRefresher.get() else null }))
                // Live TV fork: pictures asked for in the app's name. Some sites (Wikimedia, where many
                // playlists and guides take channel logos) answer 403 to OkHttp's own user agent.
                .addInterceptor { chain ->
                    val request = chain.request()
                    if (request.header("User-Agent") != null) chain.proceed(request)
                    else chain.proceed(request.newBuilder().header("User-Agent", "Nuvio/${BuildConfig.VERSION_NAME}").build())
                }
                .addInterceptor { chain ->
                    try {
                        chain.proceed(chain.request())
                    } catch (e: java.net.SocketTimeoutException) {
                        chain.withConnectTimeout(3, TimeUnit.SECONDS)
                            .withReadTimeout(4, TimeUnit.SECONDS)
                            .proceed(chain.request())
                    }
                }
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        val imageLoaderRef: () -> ImageLoader = { SingletonImageLoader.get(this) }

        return ImageLoader.Builder(this)
            .components {
                add(HardwareBitmapSettingInterceptor { imagePerformancePreferences.hardwareBitmapsEnabled })
                add(com.nuvio.tv.core.image.PlaybackDecodeGate { imageLoaderRef().memoryCache })
                add(CustomPosterFallbackInterceptor())
                if (Build.VERSION.SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(SvgDecoder.Factory())
                add(
                    NetworkFetcher.Factory(
                        networkClient = { CollectionCoverNetworkClient(imageOkHttpClient.asNetworkClient()) },
                        cacheStrategy = {
                            StaleWhileRevalidateCacheStrategy(
                                revalidationClient = { imageOkHttpClient },
                                imageLoaderProvider = imageLoaderRef,
                            )
                        },
                        connectivityChecker = ::imageConnectivityChecker,
                    )
                )
            }
            .memoryCache {
                val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memoryInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(memoryInfo)
                val totalRamMb = memoryInfo.totalMem / (1024 * 1024)
                // Low-RAM devices (≤2GB): use 0.15 — larger cache reduces GC pressure
                // from rapid bitmap eviction during scrolling.
                // Mid-range devices (≤3GB): use 0.20 for decent image caching.
                // Normal devices (>3GB): use 0.25 for snappy image loading.
                val cachePercent = when {
                    totalRamMb <= 2048 -> 0.15
                    totalRamMb <= 3072 -> 0.20
                    else -> 0.25
                }
                // maxSizePercent takes the share of largeMemoryClass under largeHeap (512 MB on
                // 1 GB TVs, ~77 MB of bitmaps), so when MemoryBudget sizes from a smaller heap on
                // such a TV the cache takes its share from that heap too.
                val budgetHeapBytes = MemoryBudget.heapMb * 1024L * 1024L
                val builder = MemoryCache.Builder()
                val profile = com.nuvio.tv.livetv.data.PerformanceModeController.profile.value
                if (profile.prioritized) {
                    // Prioritize performance: artwork memory cache capped at the profile ceiling.
                    builder.maxSizeBytes(profile.artworkMemoryCacheBytes)
                } else if (budgetHeapBytes < Runtime.getRuntime().maxMemory()) {
                    builder.maxSizeBytes((budgetHeapBytes * cachePercent).toLong())
                } else {
                    builder.maxSizePercent(context, cachePercent)
                }
                builder.build().also(PlaybackImageCache::attach)
            }
            .diskCache {
                // Prioritize performance on a nearly full TV: artwork disk cache shrinks to 32 MB.
                val lowSpace = com.nuvio.tv.livetv.data.PerformanceModeController.prioritized &&
                    cacheDir.usableSpace < 300L * 1024 * 1024
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(if (lowSpace) 32L * 1024 * 1024 else 200L * 1024 * 1024)
                    .build()
            }
            .crossfade(false)
            .precision(coil3.size.Precision.INEXACT)
            .allowHardware(false)
            .allowRgb565(imagePerformancePreferences.rgb565Enabled)
            // 128 MB TVs decode two at a time even with Prioritize performance off.
            .bitmapFactoryMaxParallelism(
                if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized ||
                    com.nuvio.tv.livetv.data.DevicePerformancePrefs.isLowHeap(this)
                ) 2 else 4
            )
            .build()
    }
}
