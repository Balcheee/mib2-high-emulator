"""Convert J9 2.3 ROM classes (lsd.jxe) to standard .class files (version 48).
   python convert.py LSD.JXE OUTDIR      -> OUTDIR/hmi.jar (app classes) and OUTDIR/jre.jar (the unit's own runtime)"""
import os, sys, re, struct, zipfile, collections
from multiprocessing import Pool
from j9img import Img, S
P = struct.pack
LEN = [1] * 256
for o in (0x10,0x12,0x15,0x16,0x17,0x18,0x19,0x36,0x37,0x38,0x39,0x3a,0xbc): LEN[o] = 2
for o in (0x11,0x13,0x14,0x84,0xf9,*range(0x99,0xa9),*range(0xb2,0xba),0xbb,0xbd,0xc0,0xc1,0xc6,0xc7): LEN[o] = 3
LEN[0xc5] = 4; LEN[0xc8] = LEN[0xc9] = 5; LEN[0xd5] = 6
BAD = [o for o in range(0xc4, 256) if o not in (0xc5,0xc6,0xc7,0xc8,0xc9,0xd5,0xd7,0xe7,0xf9)] + [0xba,0xa8,0xa9]
BAD = set(BAD) | {0xc4}
DESC = re.compile(r'\[*(?:[BCDFIJSZ]|L[^;]+;)')
_sig = {}
def sig(s):
    r = _sig.get(s)
    if r is None:
        a, ret = s[1:].split(')'); r = _sig[s] = (DESC.findall(a), ret)
    return r
def width(t): return 0 if t == 'V' else 2 if t in 'JD' else 1

def decode(b):
    out = []; p = 0; n = len(b)
    while p < n:
        op = b[p]
        if op in BAD: raise ValueError(f'opcode {op:#x} at {p}')
        if op == 0xaa:
            q = (p + 4) & ~3; lo, hi = S('<ii', b, q + 4); l = q + 12 + 4 * (hi - lo + 1) - p
        elif op == 0xab:
            q = (p + 4) & ~3; l = q + 8 + 8 * S('<i', b, q + 4)[0] - p
        else: l = LEN[op]
        out.append((p, op, l)); p += l
    if p != n: raise ValueError('misaligned end')
    return out

# stack effect (pops as kinds from top, pushes) for simple opcodes. kinds: x = other, F = float
def _tbl():
    T = {}
    def s(ops, pops, push):
        for o in ops: T[o] = (pops, push)
    s([0], '', 0); s(range(1, 9), '', 1); s((9, 10, 14, 15), '', 2); s((11, 12, 13, 0x10, 0x11), '', 1)
    s((0x15, 0x17, 0x19, *range(0x1a, 0x1e), *range(0x22, 0x26), *range(0x2a, 0x2e), 0xd7), '', 1)
    s((0x16, 0x18, *range(0x1e, 0x22), *range(0x26, 0x2a)), '', 2)
    s((0x2e, 0x30, 0x32, 0x33, 0x34, 0x35), 'xx', 1); s((0x2f, 0x31), 'xx', 2)
    s((0x36, 0x3a, *range(0x3b, 0x3f), *range(0x4b, 0x4f)), 'x', 0); s((0x38, *range(0x43, 0x47)), 'F', 0)
    s((0x37, 0x39, *range(0x3f, 0x43), *range(0x47, 0x4b)), 'xx', 0)
    s((0x4f, 0x53, 0x54, 0x55, 0x56), 'xxx', 0); s((0x51,), 'Fxx', 0); s((0x50, 0x52), 'xxxx', 0)
    s((0x57,), '', None)
    for k in range(5):
        b = 0x60 + 4 * k; s((b,), 'xx', 1); s((b + 1, b + 3), 'xxxx', 2); s((b + 2,), 'FF', 1)
    s((0x74,), 'x', 1); s((0x75, 0x77), 'xx', 2); s((0x76,), 'F', 1)
    s((0x78, 0x7a, 0x7c, 0x7e, 0x80, 0x82), 'xx', 1); s((0x79, 0x7b, 0x7d), 'xxx', 2); s((0x7f, 0x81, 0x83), 'xxxx', 2)
    s((0x84, 0xd5), '', 0)
    s((0x85, 0x87), 'x', 2); s((0x86, 0x91, 0x92, 0x93), 'x', 1); s((0x88, 0x89, 0x8e, 0x90), 'xx', 1); s((0x8a, 0x8f), 'xx', 2)
    s((0x8b,), 'F', 1); s((0x8c, 0x8d), 'F', 2)
    s((0x94, 0x97, 0x98), 'xxxx', 1); s((0x95, 0x96), 'FF', 1)
    s(range(0x99, 0x9f), 'x', 0); s(range(0x9f, 0xa7), 'xx', 0); s((0xa7, 0xc8), '', 0)
    s((0xaa, 0xab), 'x', 0); s((0xbb,), '', 1); s((0xbc, 0xbd, 0xbe, 0xc0, 0xc1), 'x', 1); s((0xbf, 0xc2, 0xc3, 0xc6, 0xc7), 'x', 0)
    s((0x14, 0xf9), '', 2); s((0xe7,), '', 0)
    return T
EFF = _tbl()
TERM = {0xa7, 0xc8, 0xaa, 0xab, 0xac, 0xad, 0xae, 0xaf, 0xb0, 0xb1, 0xbf}
E = frozenset()
FINAL = {(b'java/lang/Object', n) for n in (b'getClass', b'wait', b'notify', b'notifyAll')}

class Conv:
    def __init__(s, im, c):
        s.im, s.c = im, c; s.sh = im.srp(c + 0x48); s.base = c + 0x68
        s.pool = []; s.idx = {}; s.n = 1
    def add(s, key, enc):
        i = s.idx.get(key)
        if i is None:
            i = s.idx[key] = s.n; s.n += 2 if key[0] in 'JD' and len(key[0]) == 1 else 1
            s.pool.append(None); k = len(s.pool) - 1; s.pool[k] = enc()
        return i
    def utf(s, b): return s.add(('U', b), lambda: b'\x01' + P('>H', len(b)) + b)
    def cls(s, b): return s.add(('C', b), lambda: P('>BH', 7, s.utf(b)))
    def nat(s, n, t): return s.add(('N', n, t), lambda: P('>BHH', 12, s.utf(n), s.utf(t)))
    def ref(s, tag, i):
        c, n, t = s.member(i); return s.add(('R', tag, c, n, t), lambda: P('>BHH', tag, s.cls(c), s.nat(n, t)))
    def string(s, b): return s.add(('S', b), lambda: P('>BH', 8, s.utf(b)))
    def num(s, i, k):                                        # k: 'I' 'F' (4 bytes) 'J' 'D' (8 bytes)
        r = s.im.d[s.base + 8 * i:][:4 if k in 'IF' else 8] if False else s.im.d[s.base + 8 * i:s.base + 8 * i + (4 if k in 'IF' else 8)]
        return s.numraw(r, k)
    def numraw(s, r, k): return s.add((k, r), lambda: bytes([{'I': 3, 'F': 4, 'J': 5, 'D': 6}[k]]) + r[::-1])
    def kind(s, i): return s.im.d[s.sh + i // 2] >> (4 * (i & 1)) & 15
    def cname(s, i): return s.im.utf(s.im.srp(s.base + 8 * i))
    def nested(s, im, c, name):
        """InnerClasses attribute from the ROM class: 0x50 outer class, 0x54 own access flags, 0x58/0x5c the classes declared inside"""
        e = []; outer = im.utf(im.srp(c + 0x50)) if im.u32(c + 0x50) else None
        if outer and name.startswith(outer + b'$'): e.append((name, outer, im.u32(c + 0x54)))
        n = im.u32(c + 0x58); a = im.srp(c + 0x5c)
        for i in range(n):
            x = im.utf(im.srp(a + 4 * i)); at = im.names.get(x.decode())
            if x.startswith(name + b'$'): e.append((x, name, im.u32(at + 0x54) if at else 1))
        if not e: return P('>H', 0)
        b = P('>H', len(e)) + b''.join(P('>HHHH', s.cls(x), s.cls(o), s.utf(x[len(o) + 1:]), f & 0x761f) for x, o, f in e)
        return P('>HHI', 1, s.utf(b'InnerClasses'), len(b)) + b
    def member(s, i):
        o = s.base + 8 * i; q = s.im.srp(o + 4)
        return s.cname(s.im.u32(o) & 0xffff), s.im.utf(s.im.srp(q)), s.im.utf(s.im.srp(q + 4))

    def floats(s, m, ins):
        """Which int/float-ambiguous ldc instructions feed a float consumer (worklist dataflow)."""
        b = m['code']; at = {p: k for k, (p, _, _) in enumerate(ins)}; fl = set(); seen = {}
        ret = sig(m['sig'].decode('utf8', 'replace'))[1]
        work = [(0, ())] + [(at[h], (E,)) for _, _, h, _ in m['ex'] if h in at]
        while work:
            k, st = work.pop(); old = seen.get(k)
            if old is not None:
                if len(old) != len(st): raise ValueError('stack depth mismatch')
                new = tuple(a | c for a, c in zip(old, st))
                if new == old: continue
                st = new
            seen[k] = st; st = list(st); p, op, l = ins[k]
            def pop(kinds):
                for x in kinds:
                    v = st.pop()
                    if x == 'F': fl.update(v)
            if op in (0x12, 0x13):
                i = b[p + 1] if op == 0x12 else S('<H', b, p + 1)[0]
                st.append(frozenset((p,)) if s.kind(i) == 0 else E)
            elif op == 0x57: st.pop()
            elif op == 0x58: st.pop(); st.pop()
            elif op == 0x59: st.append(st[-1])
            elif op == 0x5a: st[-2:] = [st[-1], st[-2], st[-1]]
            elif op == 0x5b: st[-3:] = [st[-1], st[-3], st[-2], st[-1]]
            elif op == 0x5c: st += st[-2:]
            elif op == 0x5d: st[-3:] = st[-2:] + st[-3:]
            elif op == 0x5e: st[-4:] = st[-2:] + st[-4:]
            elif op == 0x5f: st[-1], st[-2] = st[-2], st[-1]
            elif 0xb2 <= op <= 0xb5:
                t = s.member(S('<H', b, p + 1)[0])[2].decode()
                if op in (0xb3, 0xb5): pop('F' if t == 'F' else 'x' * width(t))
                if op in (0xb4, 0xb5): st.pop()
                if op in (0xb2, 0xb4): st += [E] * width(t)
            elif 0xb6 <= op <= 0xb9:
                a, r = sig(s.member(S('<H', b, p + 1)[0])[2].decode('utf8', 'replace'))
                for t in reversed(a): pop('F' if t == 'F' else 'x' * width(t))
                if op != 0xb8: st.pop()
                st += [E] * width(r)
            elif op == 0xc5:
                pop('x' * b[p + 3]); st.append(E)
            elif 0xac <= op <= 0xb1:
                if op in (0xad, 0xb0) and ret == 'F': pop('F')
                continue
            else:
                pops, push = EFF[op]; pop(pops); st += [E] * push
            nx = []
            if op not in TERM and k + 1 < len(ins): nx.append(k + 1)
            if 0x99 <= op <= 0xa7 or op in (0xc6, 0xc7): nx.append(at[p + S('<h', b, p + 1)[0]])
            elif op == 0xc8: nx.append(at[p + S('<i', b, p + 1)[0]])
            elif op in (0xaa, 0xab):
                q = (p + 4) & ~3; nx.append(at[p + S('<i', b, q)[0]])
                if op == 0xaa: nx += [at[p + S('<i', b, o)[0]] for o in range(q + 12, p + l, 4)]
                else: nx += [at[p + S('<i', b, o)[0]] for o in range(q + 12, p + l, 8)]
            t = tuple(st)
            for x in nx: work.append((x, t))
        return fl

    def ldc(s, m, p, i): return s.string(s.cname(i)) if s.kind(i) == 1 else s.cls(s.cname(i)) if s.kind(i) == 2 else s.num(i, 'F' if p in m['fl'] else 'I')

    def code(s, m):
        b = m['code']; ins = m['ins']; out = bytearray(); ret = sig(m['sig'].decode('utf8', 'replace'))[1]
        R = {'V': 0xb1, 'J': 0xad, 'F': 0xae, 'D': 0xaf}.get(ret, 0xb0 if ret[0] in 'L[' else 0xac)
        k = len(ins)
        while k and ins[k - 1][1] == 0 and len(ins) - k < 3: k -= 1        # drop alignment padding
        if ins[k - 1][1] in TERM: ins = ins[:k]
        iface = False
        for p, op, l in ins:
            h = lambda: S('<H', b, p + 1)[0]
            if op == 0x12:
                j = s.ldc(m, p, b[p + 1])
                if j > 255: raise ValueError('ldc index overflow')
                out += bytes((0x12, j))
            elif op == 0x13: out += P('>BH', 0x13, s.ldc(m, p, h()))
            elif op == 0x14: out += P('>BH', 0x14, s.num(h(), 'J'))
            elif op == 0xf9: out += P('>BH', 0x14, s.num(h(), 'D'))
            elif 0xb2 <= op <= 0xb5: out += P('>BH', op, s.ref(9, h()))
            elif 0xb6 <= op <= 0xb8:
                if op == 0xb7 and s.member(h())[:2] in FINAL: op = 0xb6     # J9 rewrote virtual calls to Object's final methods
                out += P('>BH', op, s.ref(10, h()))
            elif op == 0xe7: iface = True; continue                        # e7 00 b9 idx -> invokeinterface idx n 0
            elif op == 0 and iface: continue
            elif op == 0xb9:
                n = 1 + sum(width(t) for t in sig(s.member(h())[2].decode('utf8', 'replace'))[0])
                out += P('>BHBB', op, s.ref(11, h()), n, 0); iface = False
            elif op in (0xbb, 0xbd, 0xc0, 0xc1): out += P('>BH', op, s.cls(s.cname(h())))
            elif op == 0xc5: out += P('>BHB', op, s.cls(s.cname(h())), b[p + 3])
            elif op == 0xd7: out.append(0x2a)
            elif op == 0xd5: out += P('>BBHh', 0xc4, 0x84, h(), S('<h', b, p + 3)[0])
            elif 0xac <= op <= 0xb1: out.append(R)
            elif op == 0x11 or 0x99 <= op <= 0xa7 or op in (0xc6, 0xc7): out += P('>Bh', op, S('<h', b, p + 1)[0])
            elif op in (0xc8, 0xc9): out += P('>Bi', op, S('<i', b, p + 1)[0])
            elif op in (0xaa, 0xab):
                q = (p + 4) & ~3; out += bytes((op,)) + bytes(q - p - 1)
                for o in range(q, p + l, 4): out += b[o:o + 4][::-1]
            else: out += b[p:p + l]
        return bytes(out)

    def build(s):
        im, c = s.im, s.c; d = im.d; ms = list(im.methods(c))
        for m in ms:                                                        # ldc constants first: index must fit in a byte
            has = not m['mod'] & 0x500; m['ins'] = decode(m['code']) if has else []
            m['fl'] = E
            if any(op in (0x12, 0x13) for _, op, _ in m['ins']): m['fl'] = s.floats(m, m['ins'])
        todo = [(m, p, m['code'][p + 1]) for m in ms for p, op, _ in m['ins'] if op == 0x12]
        # reserve the slots, then encode (encoding a String adds a Utf8 entry after the reserved block)
        late = []
        for m, p, i in todo:
            if s.kind(i) in (1, 2):
                b = s.cname(i); key = ('S' if s.kind(i) == 1 else 'C', b)
                if key not in s.idx: s.idx[key] = s.n; s.n += 1; s.pool.append(None); late.append((len(s.pool) - 1, key))
            else: s.num(i, 'F' if p in m['fl'] else 'I')
        for k, (t, b) in late: s.pool[k] = P('>BH', 8 if t == 'S' else 7, s.utf(b))
        mod = im.u32(c + 16); name = im.utf(im.srp(c + 8)); sup = im.utf(im.srp(c + 12)) if im.u32(c + 12) else None
        o = im.srp(c + 24); ifs = [im.utf(im.srp(o + 4 * k)) for k in range(im.u32(c + 20))]
        body = bytearray(P('>HHHH', mod & 0x7611 | 0x20, s.cls(name), s.cls(sup) if sup else 0, len(ifs)))
        for x in ifs: body += P('>H', s.cls(x))
        nf = im.u32(c + 0x24); body += P('>H', nf); f = im.srp(c + 0x28)
        for _ in range(nf):
            n, t, md = im.utf(im.srp(f)), im.utf(im.srp(f + 4)), im.u32(f + 8); f += 12; at = b''
            if md & 0x400000:
                w = 8 if md & 0x40000 else 4; raw = d[f:f + w]; f += w; ty = t.decode('utf8', 'replace')
                if ty in ('J', 'D', 'F'): ci = s.numraw(raw, ty)
                elif ty in 'IZBCS': ci = s.numraw(raw, 'I')
                else: ci = s.string(s.cname(S('<I', raw)[0]))
                at = P('>HIH', s.utf(b'ConstantValue'), 2, ci)
            if md & 0x40000000: f += 4
            body += P('>HHHH', md & 0x50df, s.utf(n), s.utf(t), 1 if at else 0) + at
        body += P('>H', len(ms))
        for m in ms:
            at = []
            if not m['mod'] & 0x500:
                cd = s.code(m); ex = b''.join(P('>HHHH', a, min(z, len(cd)), h, s.cls(s.cname(t)) if t else 0) for a, z, h, t in m['ex'])
                x = P('>HHI', m['stack'], m['args'] + m['temps'], len(cd)) + cd + P('>H', len(m['ex'])) + ex + P('>H', 0)
                at.append(P('>HI', s.utf(b'Code'), len(x)) + x)
            if m['throws']:
                x = P('>H', len(m['throws'])) + b''.join(P('>H', s.cls(t)) for t in m['throws'])
                at.append(P('>HI', s.utf(b'Exceptions'), len(x)) + x)
            body += P('>HHHH', m['mod'] & 0xd3f, s.utf(m['name']), s.utf(m['sig']), len(at)) + b''.join(at)
        body += s.nested(im, c, name)
        return P('>IHHH', 0xcafebabe, 0, 48, s.n) + b''.join(s.pool) + bytes(body)

_im = None
def init(p): global _im; _im = Img(p); _im.names = dict(_im.toc)
def work(chunk):
    r = []
    for n, c in chunk:
        try: r.append((n, Conv(_im, c).build(), None))
        except Exception as e: r.append((n, None, f'{type(e).__name__}: {e}'))
    return r
if __name__ == '__main__':
    src, out = sys.argv[1:3]; os.makedirs(out, exist_ok=True); toc = Img(src).toc
    ch = [toc[i:i + 200] for i in range(0, len(toc), 200)]; bad = []; cnt = collections.Counter()
    sysp = ('java/', 'javax/', 'com/ibm/', 'com/microdoc/', 'sun/')
    with Pool(4, init, (src,)) as pool, zipfile.ZipFile(f'{out}/hmi.jar', 'w', zipfile.ZIP_DEFLATED, compresslevel=1) as zh, \
         zipfile.ZipFile(f'{out}/jre.jar', 'w', zipfile.ZIP_DEFLATED, compresslevel=1) as zj:
        for r in pool.imap(work, ch):
            for n, b, e in r:
                if e: bad.append((n, e)); continue
                j = n.startswith(sysp); cnt['jre' if j else 'hmi'] += 1; (zj if j else zh).writestr(n + '.class', b)
        with zipfile.ZipFile(src) as z:                                     # resources (properties, json)
            for i in z.infolist():
                if not i.is_dir() and i.filename != 'rom.classes' and not i.filename.startswith('META-INF'): zh.writestr(i.filename, z.read(i)); cnt['res'] += 1
    print(dict(cnt), 'failed', len(bad)); print(collections.Counter(e for _, e in bad).most_common(8)); print(bad[:6])
    sys.exit(1 if bad or not cnt['hmi'] else 0)          # a partly converted system must not be used
