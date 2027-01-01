#!/usr/bin/env python3
"""Bump one extension entry (versionCode/versionName/apkUrl+jarUrl) inside index.pb (gzip protobuf wire).

index.pb: gzip( protobuf: field 101 = ExtensionList { repeated field 1 = Extension } )
Extension: 1=name, 2=packageName, 3=Resources{1=apkUrl,501=jarUrl}, 5=versionCode, 6=versionName, 8=sources
"""
import gzip, sys

def rd_varint(b, i):
    v = 0; s = 0
    while True:
        c = b[i]; i += 1
        v |= (c & 0x7F) << s; s += 7
        if not c & 0x80: return v, i

def wr_varint(v):
    out = bytearray()
    while True:
        c = v & 0x7F; v >>= 7
        out.append(c | (0x80 if v else 0))
        if not v: return bytes(out)

def parse(b):
    i = 0; out = []
    while i < len(b):
        tag, i = rd_varint(b, i)
        f, w = tag >> 3, tag & 7
        if w == 2:
            n, i = rd_varint(b, i); out.append((f, w, b[i:i+n])); i += n
        elif w == 0:
            v, i = rd_varint(b, i); out.append((f, w, v))
        else:
            raise ValueError(f"wire {w}")
    return out

def enc(items):
    o = bytearray()
    for f, w, p in items:
        o += wr_varint((f << 3) | w)
        if w == 2: o += wr_varint(len(p)) + p
        else: o += wr_varint(p)
    return bytes(o)

PKG = "eu.kanade.tachiyomi.extension.id.magadaxx"
OLD, NEW, CODE, NAME = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]

raw = gzip.decompress(open("index.pb", "rb").read())
hits = 0
top = []
for f, w, p in parse(raw):
    if f != 101:
        top.append((f, w, p)); continue
    lst = parse(p)
    new_lst = []
    for lf, lw, lp in lst:
        ext = parse(lp)
        pkg = next((x[2].decode() for x in ext if x[0] == 2), "")
        if pkg != PKG:
            new_lst.append((lf, lw, lp)); continue
        hits += 1
        new_ext = []
        for ef, ew, ep in ext:
            if ef == 5: new_ext.append((ef, ew, CODE))
            elif ef == 6: new_ext.append((ef, ew, NAME.encode()))
            elif ef == 3:
                res = [(rf, rw, NEW.encode() if (rf in (1, 501) and rp.decode() == OLD) else rp)
                       for rf, rw, rp in parse(ep)]
                new_ext.append((ef, ew, enc(res)))
            else: new_ext.append((ef, ew, ep))
        new_lst.append((lf, lw, enc(new_ext)))
    top.append((f, w, enc(new_lst)))

assert hits == 1, f"expected 1 entry, got {hits}"
blob = gzip.compress(enc(top), mtime=0)
open("index.pb", "wb").write(blob)
open("repo/index.pb", "wb").write(blob)

for f, w, p in parse(gzip.decompress(open("index.pb", "rb").read())):
    if f != 101: continue
    for lf, lw, lp in parse(p):
        d = {x[0]: x[2] for x in parse(lp)}
        res = {x[0]: x[2].decode() for x in parse(d[3])}
        print(d[1].decode(), d[5], d[6].decode(), res.get(1))
