"""Packs the browser edition for LG and Samsung TVs. Python 3, nothing else needed.

    python pack.py <the web folder> <where the packages go>

LG:      TV OS for LG.ipk, ready to install. An .ipk is an old Unix "ar" archive with two tar.gz inside; its layout is the one
         Couch TV's packer (MIT, github.com/Seagey/couch-tv) found real LG TVs to accept.
Samsung: TV OS for Samsung.wgt, not signed yet: Samsung TVs only take apps signed with your own (free) Samsung certificate. The tool
         that installs it does that (see "How to install.txt").
"""
import gzip, io, json, os, sys, tarfile, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
WHEN = 1790000000  # one fixed moment for every file, so the same input always gives the same package


def files(web, extra):
    """Everything that goes in: (path inside the app, bytes)."""
    out = {}
    for d, _, names in os.walk(web):
        for n in names:
            p = os.path.join(d, n)
            out[os.path.relpath(p, web).replace(os.sep, "/")] = open(p, "rb").read()
    out.update(extra)
    return sorted(out.items())


def tar_gz(entries):
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.GNU_FORMAT) as t:
        for name, data in entries:
            i = tarfile.TarInfo(name)
            i.mtime, i.uid, i.gid, i.uname, i.gname = WHEN, 0, 0, "root", "root"
            if data is None:
                i.type, i.mode = tarfile.DIRTYPE, 0o755
                t.addfile(i)
            else:
                i.size, i.mode = len(data), 0o644
                t.addfile(i, io.BytesIO(data))
    out = io.BytesIO()
    with gzip.GzipFile(fileobj=out, mode="wb", mtime=WHEN, filename="") as z:
        z.write(raw.getvalue())
    return out.getvalue()


def ar(members):
    out = [b"!<arch>\n"]
    for name, data in members:
        out += [name.encode().ljust(16), str(WHEN).encode().ljust(12), b"0".ljust(6), b"0".ljust(6), b"100644".ljust(8), str(len(data)).encode().ljust(10), b"`\n", data]
        if len(data) % 2:
            out.append(b"\n")
    return b"".join(out)


def lg(web, out):
    info = json.load(open(os.path.join(HERE, "lg", "appinfo.json"), encoding="utf-8"))
    app, ver = info["id"], info["version"]
    body = files(web, {"appinfo.json": json.dumps(info, indent=2).encode(), "icon.png": open(os.path.join(HERE, "lg", "icon.png"), "rb").read(), "largeIcon.png": open(os.path.join(HERE, "lg", "largeIcon.png"), "rb").read()})
    base, package = "usr/palm/applications/" + app, "usr/palm/packages/" + app
    folders = {"usr", "usr/palm", "usr/palm/applications", "usr/palm/packages", base, package}
    for name, _ in body:
        while "/" in name:
            name = name.rsplit("/", 1)[0]
            folders.add(base + "/" + name)
    data = [("./" + f, None) for f in sorted(folders)]
    data += [("./" + base + "/" + n, b) for n, b in body]
    data.append(("./" + package + "/packageinfo.json", json.dumps({"id": app, "version": ver, "app": app}, indent=2).encode()))
    size = sum(len(b) for _, b in body)
    control = "Package: %s\nVersion: %s\nSection: misc\nPriority: optional\nArchitecture: all\nInstalled-Size: %d\nMaintainer: N/A <nobody@example.com>\nDescription: This is a webOS application.\nwebOS-Package-Format-Version: 2\nwebOS-Packager-Version: x.y.x\n" % (app, ver, size)
    open(out, "wb").write(ar([("debian-binary", b"2.0\n"), ("control.tar.gz", tar_gz([("./control", control.encode())])), ("data.tar.gz", tar_gz(data))]))


def samsung(web, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in files(web, {"config.xml": open(os.path.join(HERE, "samsung", "config.xml"), "rb").read()}):
            i = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            i.external_attr = 0o644 << 16
            i.compress_type = zipfile.ZIP_STORED if name.endswith((".jpg", ".png", ".mp4", ".wav")) else zipfile.ZIP_DEFLATED
            z.writestr(i, data)


if __name__ == "__main__":
    web, to = sys.argv[1], sys.argv[2]
    os.makedirs(to, exist_ok=True)
    lg(web, os.path.join(to, "TV OS for LG.ipk"))
    samsung(web, os.path.join(to, "TV OS for Samsung.wgt"))
    for n in sorted(os.listdir(to)):
        print(n, os.path.getsize(os.path.join(to, n)))
