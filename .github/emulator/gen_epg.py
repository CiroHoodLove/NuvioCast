import datetime, sys
now = datetime.datetime.now(datetime.timezone.utc).replace(minute=0, second=0, microsecond=0)
def fmt(dt): return dt.strftime("%Y%m%d%H%M%S +0000")
channels = [("test1","Test One"),("test2","Test Two"),("test3","Test Three"),("test4","Test Four")]
out = ['<?xml version="1.0" encoding="UTF-8"?>','<tv>']
for cid,name in channels:
    out.append(f'<channel id="{cid}"><display-name>{name}</display-name></channel>')
for cid,name in channels:
    for i in range(-2, 10):
        s = now + datetime.timedelta(hours=i); e = s + datetime.timedelta(hours=1)
        out.append(f'<programme start="{fmt(s)}" stop="{fmt(e)}" channel="{cid}"><title>Show {cid} {s.strftime("%H:%M")}</title><desc>Test programme on {name}</desc><category>Test</category></programme>')
out.append('</tv>')
open(sys.argv[1],"w").write("\n".join(out))
print("epg written")
