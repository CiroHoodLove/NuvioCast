package com.nuvio.tv.livetv.ondemand

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.R
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.muiCard
import com.nuvio.tv.livetv.mui.muiSideKeysInside
import com.nuvio.tv.livetv.mui.muiTrapSideKeys
import kotlinx.coroutines.delay

/**
 * Board 28: Manage VOD Groups in Mui style (with Tidy View toggles when active, per-group
 * sort / visibility / rename / reorder, Select all / Deselect all / Reset to Default / Done,
 * and a Save / Discard confirmation when backing out with unsaved changes).
 */
@Composable
internal fun MuiManageVodGroupsPanel(
    groups: List<VodGroupEntry>,
    defaultSortLabel: String,
    tidy: OnDemandViewModel.TidySettings?,
    onDone: (edited: List<VodGroupEntry>, tidyHidden: Set<String>?) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    var workingGroups by remember(groups) { mutableStateOf(groups) }
    var workingParts by remember(tidy) { mutableStateOf(tidy?.parts.orEmpty()) }
    var hiddenTidyFolders by remember(tidy) { mutableStateOf(tidy?.hidden?.mapTo(HashSet()) { it.id }.orEmpty()) }
    var sortingGroup by remember { mutableStateOf<VodGroupEntry?>(null) }
    var renamingGroup by remember { mutableStateOf<VodGroupEntry?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val initialTidyHidden = remember(tidy) {
        if (tidy == null) null
        else (tidy.parts.filter { !it.on }.map { it.id } + tidy.hidden.map { it.id }).toSet()
    }
    val currentTidyHidden = if (tidy == null) null else {
        (workingParts.filter { !it.on }.map { it.id } + hiddenTidyFolders).toSet()
    }
    val dirty = workingGroups != groups || currentTidyHidden != initialTidyHidden

    BackHandler(enabled = sortingGroup == null && renamingGroup == null && !confirmDiscard) {
        if (dirty) confirmDiscard = true else onDismiss()
    }

    val firstFocus = remember { FocusRequester() }
    var restoreFocusToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(restoreFocusToken) {
        if (restoreFocusToken > 0) {
            delay(60)
            runCatching { firstFocus.requestFocus() }
        }
    }

    MuiScale {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Mui.Veil)
                .muiSideKeysInside()
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .focusProperties { canFocus = !confirmDiscard && sortingGroup == null && renamingGroup == null }
                    .width(760.dp)
                    .heightIn(max = 570.dp)
                    .muiCard(26.dp)
                    .padding(24.dp)
            ) {
                MuiText(
                    text = stringResource(R.string.iptv_od_manage_groups),
                    size = 22,
                    strong = true,
                    color = Mui.Text
                )
                Spacer(Modifier.height(14.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (tidy != null && workingParts.isNotEmpty()) {
                        item(key = "__tidy_header__") {
                            MuiText(
                                text = stringResource(R.string.iptv_od_tidy_view),
                                size = 13,
                                strong = true,
                                color = Mui.Dim,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        items(workingParts, key = { "part:${it.id}" }) { part ->
                            MuiTidyPartRow(
                                part = part,
                                requester = if (part == workingParts.first()) firstFocus else null,
                                onToggle = {
                                    workingParts = workingParts.map {
                                        if (it.id == part.id) it.copy(on = !it.on) else it
                                    }
                                }
                            )
                        }
                        val hiddenList = tidy.hidden.filter { it.id in hiddenTidyFolders }
                        if (hiddenList.isNotEmpty()) {
                            item(key = "__tidy_hidden_header__") {
                                MuiText(
                                    text = stringResource(R.string.iptv_od_hidden_in_tidy),
                                    size = 13,
                                    strong = true,
                                    color = Mui.Dim,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                )
                            }
                            items(hiddenList, key = { "hidden:${it.id}" }) { entry ->
                                MuiTidyHiddenRow(entry = entry) {
                                    hiddenTidyFolders = hiddenTidyFolders - entry.id
                                }
                            }
                        }
                        item(key = "__groups_header__") {
                            MuiText(
                                text = stringResource(R.string.iptv_od_groups_section),
                                size = 13,
                                strong = true,
                                color = Mui.Dim,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }
                    }

                    itemsIndexed(workingGroups, key = { _, g -> g.uid }) { index, group ->
                        MuiGroupManageRow(
                            group = group,
                            defaultSortLabel = defaultSortLabel,
                            canMoveUp = index > 0,
                            canMoveDown = index < workingGroups.lastIndex,
                            requester = if (tidy == null && index == 0) firstFocus else null,
                            onSort = { sortingGroup = group },
                            onToggleVisible = {
                                workingGroups = workingGroups.map {
                                    if (it.uid == group.uid) it.copy(visible = !it.visible) else it
                                }
                            },
                            onRename = { renamingGroup = group },
                            onMoveUp = {
                                if (index > 0) {
                                    val mutable = workingGroups.toMutableList()
                                    val item = mutable.removeAt(index)
                                    mutable.add(index - 1, item)
                                    workingGroups = mutable
                                }
                            },
                            onMoveDown = {
                                if (index < workingGroups.lastIndex) {
                                    val mutable = workingGroups.toMutableList()
                                    val item = mutable.removeAt(index)
                                    mutable.add(index + 1, item)
                                    workingGroups = mutable
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MuiPill(
                        text = stringResource(R.string.iptv_od_select_all),
                        selected = false,
                        height = 42.dp,
                        onClick = { workingGroups = workingGroups.map { it.copy(visible = true) } }
                    )
                    MuiPill(
                        text = stringResource(R.string.iptv_od_deselect_all),
                        selected = false,
                        height = 42.dp,
                        onClick = { workingGroups = workingGroups.map { it.copy(visible = false) } }
                    )
                    MuiPill(
                        text = stringResource(R.string.iptv_od_reset_default),
                        selected = false,
                        height = 42.dp,
                        onClick = onReset
                    )
                    Spacer(Modifier.weight(1f))
                    MuiPill(
                        text = stringResource(R.string.iptv_od_done),
                        selected = true,
                        height = 42.dp,
                        requester = if (workingGroups.isEmpty() && workingParts.isEmpty()) firstFocus else null,
                        onClick = { onDone(workingGroups, currentTidyHidden) }
                    )
                }
            }

            if (confirmDiscard) {
                MuiSaveChangesCard(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = MuiMargin, end = MuiMargin),
                    onSave = {
                        confirmDiscard = false
                        onDone(workingGroups, currentTidyHidden)
                    },
                    onDiscard = {
                        confirmDiscard = false
                        onDismiss()
                    },
                    onDismiss = { confirmDiscard = false; restoreFocusToken++ }
                )
            }

            sortingGroup?.let { group ->
                MuiVodSortDrawer(
                    title = stringResource(R.string.iptv_od_sort_title, group.displayName),
                    current = VodSort.parse(group.sort)?.first,
                    useDefaultLabel = stringResource(R.string.iptv_od_sort_default, defaultSortLabel),
                    onPick = { picked ->
                        val encoded = picked?.let { VodSort.encode(it) }
                        workingGroups = workingGroups.map {
                            if (it.uid == group.uid) it.copy(sort = encoded) else it
                        }
                        sortingGroup = null
                        restoreFocusToken++
                    },
                    onDismiss = { sortingGroup = null; restoreFocusToken++ }
                )
            }

            renamingGroup?.let { group ->
                MuiRenameGroupDialog(
                    initialName = group.displayName,
                    defaultName = group.defaultName,
                    onSave = { newName ->
                        val trimmed = newName.trim()
                        workingGroups = workingGroups.map {
                            if (it.uid != group.uid) it
                            else if (trimmed.isEmpty() || trimmed == it.defaultName) {
                                it.copy(name = it.defaultName, manuallyNamed = false)
                            } else {
                                it.copy(name = trimmed, manuallyNamed = true)
                            }
                        }
                        renamingGroup = null
                        restoreFocusToken++
                    },
                    onDismiss = { renamingGroup = null; restoreFocusToken++ }
                )
            }
        }
    }
}

@Composable
private fun MuiTidyPartRow(
    part: OnDemandViewModel.TidyPart,
    requester: FocusRequester?,
    onToggle: () -> Unit
) {
    MuiFocusBox(
        shape = RoundedCornerShape(14.dp),
        scale = 1.02f,
        requester = requester,
        fill = Mui.Focus,
        onClick = onToggle
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (focused) Mui.Focus else Mui.Raised)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MuiText(part.label, size = 16, color = Mui.Text, modifier = Modifier.weight(1f))
            MuiText(
                text = stringResource(if (part.on) R.string.iptv_od_on else R.string.iptv_od_off),
                size = 14,
                strong = part.on,
                color = if (part.on) Mui.accent else Mui.Dim
            )
        }
    }
}

@Composable
private fun MuiTidyHiddenRow(
    entry: OnDemandViewModel.TidyHiddenEntry,
    onShow: () -> Unit
) {
    MuiFocusBox(
        shape = RoundedCornerShape(14.dp),
        scale = 1.02f,
        fill = Mui.Focus,
        onClick = onShow
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (focused) Mui.Focus else Mui.Raised)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MuiText(entry.name, size = 16, color = Mui.Text, modifier = Modifier.weight(1f))
            MuiText(stringResource(R.string.iptv_od_show), size = 14, strong = true, color = Mui.accent)
        }
    }
}

@Composable
private fun MuiGroupManageRow(
    group: VodGroupEntry,
    defaultSortLabel: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    requester: FocusRequester?,
    onSort: () -> Unit,
    onToggleVisible: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val sortText = group.sort?.let { sortLabel(it) } ?: defaultSortLabel
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Mui.Raised)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            Icons.Default.Folder,
            contentDescription = null,
            tint = if (group.visible) Mui.Text else Mui.Dim,
            modifier = Modifier.size(18.dp)
        )
        MuiText(
            text = group.displayName,
            size = 16,
            color = if (group.visible) Mui.Text else Mui.Dim,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        MuiFocusBox(
            shape = RoundedCornerShape(10.dp),
            scale = 1.03f,
            requester = requester,
            fill = Mui.Focus,
            onClick = onSort
        ) { focused ->
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (focused) Mui.Focus else Mui.Card)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                MuiText(sortText, size = 13, color = if (focused) Mui.Text else Mui.Dim, maxLines = 1)
            }
        }
        RowIconButton(
            icon = if (group.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
            tint = if (group.visible) Mui.Text else Mui.Dim,
            onClick = onToggleVisible
        )
        RowIconButton(
            icon = Icons.Default.Edit,
            tint = Mui.Text,
            onClick = onRename
        )
        RowIconButton(
            icon = Icons.Default.KeyboardArrowUp,
            tint = if (canMoveUp) Mui.Text else Mui.Dim.copy(alpha = 0.35f),
            onClick = { if (canMoveUp) onMoveUp() }
        )
        RowIconButton(
            icon = Icons.Default.KeyboardArrowDown,
            tint = if (canMoveDown) Mui.Text else Mui.Dim.copy(alpha = 0.35f),
            onClick = { if (canMoveDown) onMoveDown() }
        )
    }
}

@Composable
private fun RowIconButton(
    icon: ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    MuiFocusBox(
        shape = RoundedCornerShape(10.dp),
        scale = 1.05f,
        fill = Mui.Focus,
        onClick = onClick
    ) { focused ->
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (focused) Mui.Focus else Mui.Card),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MuiSaveChangesCard(
    modifier: Modifier = Modifier,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    val saveFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { saveFocus.requestFocus() }
    }
    Column(
        modifier = modifier
            .width(300.dp)
            .muiCard(22.dp)
            .padding(20.dp)
    ) {
        MuiText(
            text = stringResource(R.string.iptv_od_save_changes),
            size = 18,
            strong = true,
            color = Mui.Text
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MuiPill(
                text = stringResource(R.string.iptv_od_save),
                selected = true,
                requester = saveFocus,
                height = 42.dp,
                onClick = onSave
            )
            MuiPill(
                text = stringResource(R.string.iptv_od_discard),
                selected = false,
                height = 42.dp,
                onClick = onDiscard
            )
        }
    }
}

@Composable
private fun MuiRenameGroupDialog(
    initialName: String,
    defaultName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    var text by remember(initialName) { mutableStateOf(initialName) }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { fieldFocus.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Veil)
            .muiSideKeysInside(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .muiCard(26.dp)
                .padding(24.dp)
        ) {
            MuiText(
                text = stringResource(R.string.iptv_od_rename_group),
                size = 20,
                strong = true,
                color = Mui.Text
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Mui.Raised)
                    .border(1.dp, Mui.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Mui.Text, fontSize = 16.sp),
                    cursorBrush = SolidColor(Mui.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSave(text) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(
                    text = stringResource(R.string.iptv_od_save),
                    selected = true,
                    height = 42.dp,
                    onClick = { onSave(text) }
                )
                MuiPill(
                    text = stringResource(R.string.iptv_od_reset_default),
                    selected = false,
                    height = 42.dp,
                    onClick = { onSave(defaultName) }
                )
                MuiPill(
                    text = stringResource(R.string.iptv_od_cancel),
                    selected = false,
                    height = 42.dp,
                    onClick = onDismiss
                )
            }
        }
    }
}

/**
 * Mui context action menu (Menu button on a card, or long press on a Tidy folder).
 */
@Composable
internal fun MuiCardActionMenu(
    title: String,
    actions: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { first.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Veil)
            .muiTrapSideKeys(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .muiCard(26.dp)
                .padding(24.dp)
        ) {
            MuiText(
                text = title,
                size = 20,
                strong = true,
                color = Mui.Text,
                maxLines = 2
            )
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEachIndexed { index, (label, action) ->
                    MuiFocusBox(
                        shape = RoundedCornerShape(14.dp),
                        scale = 1.02f,
                        requester = if (index == 0) first else null,
                        fill = Mui.Focus,
                        onClick = action
                    ) { focused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (focused) Mui.Focus else Mui.Raised)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            MuiText(label, size = 16, color = Mui.Text)
                        }
                    }
                }
            }
        }
    }
}
