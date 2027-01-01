"""Read-only access to the J9 2.3 ROM image inside lsd.jxe (32-bit, little-endian)."""
import struct, zipfile
S = struct.unpack_from
class Img:
    def __init__(self, path):
        with zipfile.ZipFile(path) as z: self.d = z.read('rom.classes')
        self.toc = []; o = 0x30
        while True:
            try:
                n = self.utf(self.srp(o)); c = self.srp(o + 4)
                if not n or self.utf(self.srp(c + 8)) != n: break
            except struct.error: break
            self.toc.append((n.decode(), c)); o += 8
    def u32(self, o): return S('<I', self.d, o)[0]
    def u16(self, o): return S('<H', self.d, o)[0]
    def srp(self, o): return o + S('<i', self.d, o)[0]
    def utf(self, o):
        n = self.u16(o); return self.d[o + 2:o + 2 + n]
    def methods(self, c):
        """Yields dicts; walks method records exactly, no scanning."""
        m = self.srp(c + 32)
        for _ in range(self.u32(c + 28)):
            mod = self.u32(m + 8); size = (self.u16(m + 14) | self.d[m + 16] << 16) * 4
            e = m + 20 + size; r = dict(name=self.utf(self.srp(m)), sig=self.utf(self.srp(m + 4)), mod=mod, at=m,
                stack=self.u16(m + 12), args=self.d[m + 17], temps=self.u16(m + 18), code=self.d[m + 20:e], ex=[], throws=[])
            if mod & 0x02000000: e += 4                      # generic signature
            if mod & 0x00020000:                             # exception info
                nc, nt = self.u16(e), self.u16(e + 2); e += 4
                for _ in range(nc): r['ex'].append(S('<4I', self.d, e)); e += 16
                for _ in range(nt): r['throws'].append(self.utf(self.srp(e))); e += 4
            r['end'] = e; yield r; m = e
