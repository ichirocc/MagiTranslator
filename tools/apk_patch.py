#!/usr/bin/env python3
"""apk_patch.py OLD.apk NEW.apk OUT.patch: what the app needs to build NEW from the installed OLD (ApkPatch.java, which
describes the format). Entries that did not change are copied; changed ones stored without compression (the dex files)
go through bsdiff; the rest is taken as it is. Needs bsdiff4."""
import hashlib, struct, sys, zipfile, zlib
import bsdiff4.core


def regions(path, size):
    """name -> (start, end) of each entry with its local header and padding; '' is the tail (signature, directory)"""
    z = zipfile.ZipFile(path)
    es = sorted(z.infolist(), key=lambda i: i.header_offset)
    out, order = {}, []
    # the signing block sits between the last entry and the directory: counted as the last entry's end otherwise
    for i, e in enumerate(es):
        end = es[i + 1].header_offset if i + 1 < len(es) else None
        if end is None:
            with open(path, 'rb') as f:
                f.seek(e.header_offset + 26)
                n, x = struct.unpack('<HH', f.read(4))
            end = e.header_offset + 30 + n + x + e.compress_size
        out[e.filename] = (e.header_offset, end)
        order.append((e.filename, e.compress_type == zipfile.ZIP_STORED))
    out[''] = (max(v[1] for v in out.values()), size)
    order.append(('', True))
    return out, order


def steps(old, new, old_at, new_at, order):
    """(where, copy, add bytes, plain bytes) in the order of the new file"""
    at = 0
    for name, stored in order:
        s, e = new_at[name]
        if s != at:
            raise SystemExit(f'gap in the new file before {name}: {at} {s}')
        at = e
        part = new[s:e]
        o = old_at.get(name)
        if o and old[o[0]:o[1]] == part:
            yield o[0], len(part), b'', b''
        elif o and stored:
            control, diff, extra = bsdiff4.core.diff(old[o[0]:o[1]], part)
            pos = d = x = 0
            numbers = [bsdiff4.core.decode_int64(control[i:i + 8]) for i in range(0, len(control), 8)]
            for add, plain, seek in zip(*[iter(numbers)] * 3):
                yield o[0] + pos, 0, diff[d:d + add], extra[x:x + plain]
                d, x, pos = d + add, x + plain, pos + add + seek
        else:
            yield 0, 0, b'', part


def main(old_path, new_path, out_path):
    old, new = open(old_path, 'rb').read(), open(new_path, 'rb').read()
    old_at, _ = regions(old_path, len(old))
    new_at, order = regions(new_path, len(new))
    z = zlib.compressobj(9)
    with open(out_path, 'wb') as f:
        f.write(b'MAGIDIF1')
        for b in (old, new):
            f.write(struct.pack('>q', len(b)) + hashlib.sha256(b).digest())
        run = None   # copies that follow one another become one
        def put(w, c, a, p):
            if c or a or p:
                f.write(z.compress(struct.pack('>qiii', w, c, len(a), len(p)) + a + p))
        for w, c, a, p in steps(old, new, old_at, new_at, order):
            if run and c and run[0] + run[1] == w:
                run = (run[0], run[1] + c)
                continue
            if run:
                put(*run, b'', b'')
                run = None
            if c:
                run = (w, c)
            else:
                # bsdiff steps back before the start only after its last piece
                put(max(w, 0) if a else 0, 0, a, p)
        if run:
            put(*run, b'', b'')
        f.write(z.flush())


if __name__ == '__main__':
    main(*sys.argv[1:4])
