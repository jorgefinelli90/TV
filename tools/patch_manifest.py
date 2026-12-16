#!/usr/bin/env python3
"""
Agrega atributos del manifest que el android.jar 23 de esta máquina no conoce
(aapt los rechaza al compilar), editando el AndroidManifest.xml binario ya compilado.

Uso: patch_manifest.py entrada.apk salida.apk
Agrega a <activity>:  android:supportsPictureInPicture="true"   (id 0x010104f7)
"""
import struct
import sys
import zipfile

NAME_RES_ID = 0x010104F7          # android:supportsPictureInPicture
NAME_STR = "supportsPictureInPicture"
TARGET_ELEMENT = "activity"

CH_XML, CH_POOL, CH_RESMAP = 0x0003, 0x0001, 0x0180
CH_START_ELEM = 0x0102
UTF8_FLAG = 0x100


def read_pool(data, off):
    typ, hsize, size, count, style_count, flags, str_start, style_start = struct.unpack_from("<HHIIIIII", data, off)
    assert typ == CH_POOL and style_count == 0, "pool inesperado"
    utf8 = bool(flags & UTF8_FLAG)
    offs = struct.unpack_from("<%dI" % count, data, off + hsize)
    base = off + str_start
    strings = []
    for o in offs:
        p = base + o
        if utf8:
            n = data[p]
            p += 1
            if n & 0x80:
                n = ((n & 0x7F) << 8) | data[p]
                p += 1
            b = data[p]
            p += 1
            if b & 0x80:
                b = ((b & 0x7F) << 8) | data[p]
                p += 1
            strings.append(data[p:p + b].decode("utf-8"))
        else:
            n = struct.unpack_from("<H", data, p)[0]
            p += 2
            if n & 0x8000:
                n = ((n & 0x7FFF) << 16) | struct.unpack_from("<H", data, p)[0]
                p += 2
            strings.append(data[p:p + n * 2].decode("utf-16-le"))
    return strings, utf8, size


def write_pool(strings, utf8):
    blobs = []
    for s in strings:
        if utf8:
            raw = s.encode("utf-8")
            ln = len(s)
            def enc(v):
                return bytes([v]) if v < 0x80 else bytes([0x80 | (v >> 8), v & 0xFF])
            blobs.append(enc(ln) + enc(len(raw)) + raw + b"\x00")
        else:
            raw = s.encode("utf-16-le")
            ln = len(s)
            head = struct.pack("<H", ln) if ln < 0x8000 else struct.pack("<HH", 0x8000 | (ln >> 16), ln & 0xFFFF)
            blobs.append(head + raw + b"\x00\x00")
    offsets = []
    pos = 0
    for b in blobs:
        offsets.append(pos)
        pos += len(b)
    body = b"".join(blobs)
    while len(body) % 4:
        body += b"\x00"
    hsize = 28
    str_start = hsize + 4 * len(strings)
    size = str_start + len(body)
    out = struct.pack("<HHIIIIII", CH_POOL, hsize, size, len(strings), 0, UTF8_FLAG if utf8 else 0, str_start, 0)
    out += struct.pack("<%dI" % len(offsets), *offsets) + body
    return out


def patch(data):
    typ, hsize, total = struct.unpack_from("<HHI", data, 0)
    assert typ == CH_XML
    off = hsize
    strings, utf8, psize = read_pool(data, off)
    off += psize
    typ, rhsize, rsize = struct.unpack_from("<HHI", data, off)
    assert typ == CH_RESMAP, "falta el mapa de recursos"
    resids = list(struct.unpack_from("<%dI" % ((rsize - rhsize) // 4), data, off + rhsize))
    off += rsize
    rest = data[off:]

    if NAME_STR in strings:
        idx = strings.index(NAME_STR)
    else:
        strings.append(NAME_STR)
        idx = len(strings) - 1
    while len(resids) <= idx:
        resids.append(0)
    resids[idx] = NAME_RES_ID

    # recorre los nodos hasta el <activity> y le inserta el atributo, ordenado por id de recurso
    out_nodes = bytearray()
    pos = 0
    done = False
    while pos < len(rest):
        ctype, chs, csize = struct.unpack_from("<HHI", rest, pos)
        chunk = rest[pos:pos + csize]
        if ctype == CH_START_ELEM and not done:
            ns, name = struct.unpack_from("<II", chunk, 16)
            if strings[name] == TARGET_ELEMENT:
                a_start, a_size, a_count, id_i, cls_i, sty_i = struct.unpack_from("<HHHHHH", chunk, 24)
                attrs = [chunk[36 + i * 20: 36 + (i + 1) * 20] for i in range(a_count)]
                android_ns = None
                for a in attrs:
                    ans, aname = struct.unpack_from("<II", a, 0)
                    if ans != 0xFFFFFFFF and aname < len(resids) and resids[aname] == 0x01010003:  # android:name
                        android_ns = ans
                assert android_ns is not None, "no encontré el namespace android"
                new = struct.pack("<IIIHBBI", android_ns, idx, 0xFFFFFFFF, 8, 0, 0x12, 0xFFFFFFFF)
                # posición: antes del primer atributo con id mayor
                ins = len(attrs)
                for i, a in enumerate(attrs):
                    aname = struct.unpack_from("<I", a, 4)[0]
                    rid = resids[aname] if aname < len(resids) else 0
                    if rid > NAME_RES_ID:
                        ins = i
                        break
                attrs.insert(ins, new)
                id_i = id_i + 1 if id_i and id_i - 1 >= ins else id_i
                cls_i = cls_i + 1 if cls_i and cls_i - 1 >= ins else cls_i
                sty_i = sty_i + 1 if sty_i and sty_i - 1 >= ins else sty_i
                head = bytearray(chunk[:36])
                struct.pack_into("<HHHHHH", head, 24, a_start, a_size, a_count + 1, id_i, cls_i, sty_i)
                struct.pack_into("<I", head, 4, 36 + 20 * (a_count + 1))
                chunk = bytes(head) + b"".join(attrs)
                done = True
        out_nodes += chunk
        pos += csize
    assert done, "no encontré <%s>" % TARGET_ELEMENT

    pool = write_pool(strings, utf8)
    resmap = struct.pack("<HHI", CH_RESMAP, 8, 8 + 4 * len(resids)) + struct.pack("<%dI" % len(resids), *resids)
    body = pool + resmap + bytes(out_nodes)
    return struct.pack("<HHI", CH_XML, 8, 8 + len(body)) + body


def main():
    src, dst = sys.argv[1], sys.argv[2]
    zin = zipfile.ZipFile(src)
    zout = zipfile.ZipFile(dst, "w")
    for info in zin.infolist():
        data = zin.read(info.filename)
        if info.filename == "AndroidManifest.xml":
            data = patch(data)
        ni = zipfile.ZipInfo(info.filename, info.date_time)
        ni.compress_type = info.compress_type
        ni.external_attr = info.external_attr
        zout.writestr(ni, data)
    zout.close()
    print("manifest parcheado: android:supportsPictureInPicture")


if __name__ == "__main__":
    main()
