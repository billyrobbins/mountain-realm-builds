#!/usr/bin/env python3
"""Shardthrone resource pack generator. All art is drawn here from scratch (no vanilla pixels).
Usage: python3 gen.py <out_dir>   -> writes <out_dir>/pack/... and <out_dir>/Shardthrone-Pack.zip
Sprites are drawn at 2x vanilla resolution; .mcmeta keeps vanilla logical sizes."""
import os, sys, json, random, zipfile, hashlib
from PIL import Image

OUT = sys.argv[1]
PACK = os.path.join(OUT, 'pack')
SPR = 'assets/minecraft/textures/gui/sprites/'
GUI = 'assets/minecraft/textures/gui/'

def hx(s, a=255):
    s = s.lstrip('#'); return (int(s[0:2],16), int(s[2:4],16), int(s[4:6],16), a)
def mix(a, b, t): return tuple(int(round(a[i]+(b[i]-a[i])*t)) for i in range(4))

OUTL = hx('0a0b10')
GOLD = dict(hi=hx('f6dc93'), mid=hx('cfa650'), lo=hx('8a6426'), sh=hx('4a3313'))
GOLD_BRIGHT = dict(hi=hx('fff3c2'), mid=hx('f2cc6b'), lo=hx('b98a35'), sh=hx('6b4a1a'))
GREY = dict(hi=hx('8a8c92'), mid=hx('66686e'), lo=hx('46484e'), sh=hx('2c2d32'))
STONE = [hx('1d2230'), hx('20263a'), hx('1a1e2b'), hx('232a3d'), hx('171b26')]
STONE_HI = [hx('2a3350'), hx('2e3858'), hx('263049'), hx('33406a'), hx('222b42')]
STONE_DIS = [hx('2b2c30'), hx('2f3034'), hx('27282c'), hx('323338'), hx('242529')]
RECESS = hx('0c0e15')
TEAL = dict(hi=hx('d6fff7'), mid=hx('56e0cd'), lo=hx('1f8f88'), sh=hx('0e4a4a'))
TEAL_DIM = dict(hi=hx('6fb5ad'), mid=hx('2f7f7a'), lo=hx('1b5556'), sh=hx('0d3033'))

def save(img, rel, meta=None):
    p = os.path.join(PACK, rel); os.makedirs(os.path.dirname(p), exist_ok=True)
    img.save(p)
    if meta is not None:
        with open(p + '.mcmeta', 'w') as f: json.dump(meta, f)

def nine(w, h, border, stretch=False):
    s = {"type": "nine_slice", "width": w, "height": h, "border": border}
    if stretch: s["stretch_inner"] = True
    return {"gui": {"scaling": s}}

def noise_px(x, y, pal, seed):
    r = random.Random((x//2)*73856093 ^ (y//2)*19349663 ^ seed*83492791)
    v = r.random()
    if v < 0.50: return pal[0]
    if v < 0.68: return pal[1]
    if v < 0.84: return pal[2]
    if v < 0.93: return pal[3]
    return pal[4]

def frame(W, H, gold=GOLD, plate=STONE, cham=6, ring=None, seed=1, bot_extra=0, plate_alpha=255, thin=False):
    """Chamfered plaque: dark outline, bevelled gold band, dark inner line, stone plate.
    ring=N -> only the outer N px are drawn (hollow frame)."""
    im = Image.new('RGBA', (W, H), (0,0,0,0)); px = im.load()
    o, g = (1, 2) if thin else (2, 3)
    for y in range(H):
        for x in range(W):
            dl, dr, dt, db = x, W-1-x, y, H-1-y + bot_extra
            dx, dy = min(dl, dr), min(dt, db)
            dc = (dx + dy - cham) * 0.72
            t = min(dx, dy, dc)
            if t < 0: continue
            if ring is not None and t >= ring: continue
            if t < o: c = OUTL
            elif t < o+g:
                # which face is nearest decides the bevel shade
                if dc <= min(dx, dy): c = gold['mid']
                elif dy <= dx: c = gold['hi'] if dt <= db else gold['lo']
                else: c = gold['hi'] if dl <= dr else gold['lo']
                if t >= o+g-1 and c == gold['hi']: c = gold['mid']
                if t >= o+g-1 and c == gold['lo']: c = gold['sh']
            elif t < o+g+1: c = OUTL
            else:
                c = noise_px(x, y, plate, seed)
                if dt == o+g+1 or dl == o+g+1: c = mix(c, hx('ffffff'), 0.07)   # inner lit edge
                if db == o+g+1 or dr == o+g+1: c = mix(c, hx('000000'), 0.30)
                c = c[:3] + (plate_alpha,)
            px[x, y] = c
    return im

def gem(im, cx, cy, r, col=TEAL):
    px = im.load()
    for y in range(cy-r, cy+r+1):
        for x in range(cx-r, cx+r+1):
            if not (0 <= x < im.width and 0 <= y < im.height): continue
            d = abs(x-cx) + abs(y-cy)
            if d > r: continue
            if d == r: c = OUTL
            elif x <= cx and y <= cy: c = col['hi'] if d <= r-3 and (cx-x)+(cy-y) >= 1 else col['mid']
            elif x > cx and y > cy: c = col['sh']
            elif y <= cy: c = col['mid']
            else: c = col['lo']
            px[x, y] = c

def rect(im, x0, y0, x1, y1, c):
    px = im.load()
    for y in range(y0, y1):
        for x in range(x0, x1): px[x, y] = c

def up2(im): return im.resize((im.width*2, im.height*2), Image.NEAREST)

# ---------------- buttons ----------------
def button(gold, plate, gems, seed):
    im = frame(400, 40, gold=gold, plate=plate, cham=7, seed=seed)
    if gems:
        gem(im, 7, 19, 6, gems); gem(im, 392, 19, 6, gems)
        gem(im, 7, 20, 6, gems); gem(im, 392, 20, 6, gems)
    return im
BM = nine(200, 20, {"left": 7, "top": 3, "right": 7, "bottom": 3})
for name in ('button', 'realms_button'):
    save(button(GOLD, STONE, TEAL_DIM, 1), SPR+'widget/%s.png' % name, BM)
    save(button(GOLD_BRIGHT, STONE_HI, TEAL, 2), SPR+'widget/%s_highlighted.png' % name, BM)
    save(button(GREY, STONE_DIS, None, 3), SPR+'widget/%s_disabled.png' % name, BM)

# ---------------- sliders, text fields, checkboxes, tabs, scroller ----------------
def well(W, H, edge, fill=RECESS):
    im = Image.new('RGBA', (W, H), fill); 
    rect(im, 0, 0, W, 2, edge['lo']); rect(im, 0, H-2, W, H, edge['mid']); rect(im, 0, 0, 2, H, edge['lo']); rect(im, W-2, 0, W, H, edge['mid'])
    rect(im, 2, 2, W-2, 4, hx('05060a')); rect(im, 2, 2, 4, H-2, hx('05060a'))
    return im
S1 = nine(200, 20, 2)
save(well(400, 40, GOLD), SPR+'widget/slider.png', S1)
save(well(400, 40, GOLD_BRIGHT), SPR+'widget/slider_highlighted.png', S1)
save(well(400, 40, GOLD, hx('0a0c12')), SPR+'widget/text_field.png', S1)
save(well(400, 40, GOLD_BRIGHT, hx('0a0c12')), SPR+'widget/text_field_highlighted.png', S1)
HM = nine(8, 20, {"left": 3, "top": 3, "right": 3, "bottom": 3})
h = frame(16, 40, cham=3, seed=4); gem(h, 7, 19, 3, TEAL_DIM); gem(h, 8, 20, 3, TEAL_DIM); save(h, SPR+'widget/slider_handle.png', HM)
h = frame(16, 40, gold=GOLD_BRIGHT, plate=STONE_HI, cham=3, seed=4); gem(h, 7, 19, 3, TEAL); gem(h, 8, 20, 3, TEAL); save(h, SPR+'widget/slider_handle_highlighted.png', HM)

def checkbox(gold, sel):
    im = frame(40, 40, gold=gold, plate=[RECESS]*5, cham=5, seed=5)
    if sel:
        gem(im, 19, 19, 9, TEAL); gem(im, 20, 20, 9, TEAL)
    return im
save(checkbox(GOLD, False), SPR+'widget/checkbox.png')
save(checkbox(GOLD_BRIGHT, False), SPR+'widget/checkbox_highlighted.png')
save(checkbox(GOLD, True), SPR+'widget/checkbox_selected.png')
save(checkbox(GOLD_BRIGHT, True), SPR+'widget/checkbox_selected_highlighted.png')

def tab(gold, plate, selected):
    im = frame(260, 60, gold=gold, plate=plate, cham=6, seed=6).crop((0, 0, 260, 48))
    if selected: rect(im, 12, 6, 248, 8, TEAL['mid'])
    return im
TM = nine(130, 24, {"left": 4, "top": 4, "right": 4, "bottom": 0})
save(tab(GREY, STONE, False), SPR+'widget/tab.png', TM)
save(tab(GOLD, STONE_HI, False), SPR+'widget/tab_highlighted.png', TM)
save(tab(GOLD, STONE, True), SPR+'widget/tab_selected.png', TM)
save(tab(GOLD_BRIGHT, STONE_HI, True), SPR+'widget/tab_selected_highlighted.png', TM)

sc = Image.new('RGBA', (12, 64), GOLD['mid']); rect(sc, 0, 0, 12, 2, GOLD['hi']); rect(sc, 0, 0, 2, 64, GOLD['hi']); rect(sc, 0, 62, 12, 64, GOLD['sh']); rect(sc, 10, 0, 12, 64, GOLD['sh'])
save(sc, SPR+'widget/scroller.png', nine(6, 32, 1))
sb = Image.new('RGBA', (12, 64), RECESS); rect(sb, 0, 0, 12, 2, OUTL); rect(sb, 0, 62, 12, 64, OUTL); rect(sb, 0, 0, 2, 64, OUTL); rect(sb, 10, 0, 12, 64, OUTL)
save(sb, SPR+'widget/scroller_background.png', nine(6, 32, 1))

# ---------------- hotbar ----------------
hb = frame(364, 44, cham=5, seed=7)
for i in range(9):
    x0, y0 = (2 + 20*i)*2, 4      # 18x18 logical recess
    rect(hb, x0, y0, x0+36, y0+36, hx('0b0d14'))
    rect(hb, x0, y0, x0+36, y0+2, hx('040508')); rect(hb, x0, y0, x0+2, y0+36, hx('040508'))
    rect(hb, x0, y0+34, x0+36, y0+36, hx('2b3350')); rect(hb, x0+34, y0, x0+36, y0+36, hx('2b3350'))
    for (cx, cy) in ((x0+1, y0+1), (x0+34, y0+1), (x0+1, y0+34), (x0+34, y0+34)):   # notched corners
        rect(hb, cx-1 if cx > x0+2 else cx-1, cy-1, cx+2 if cx > x0+2 else cx+2, cy+2, hx('1d2230'))
    if i:
        rect(hb, x0-4, 4, x0, 40, GOLD['sh']); rect(hb, x0-4, 4, x0-2, 40, GOLD['lo'])
        gem(hb, x0-2, 5, 3, GOLD); gem(hb, x0-2, 38, 3, GOLD)
save(hb, SPR+'hud/hotbar.png')

sel = frame(48, 46, gold=GOLD_BRIGHT, cham=6, ring=8, bot_extra=2)
gem(sel, 23, 4, 4, TEAL); gem(sel, 24, 4, 4, TEAL)
save(sel, SPR+'hud/hotbar_selection.png')

def offhand(left):
    im = Image.new('RGBA', (58, 48), (0,0,0,0))
    slot = frame(44, 44, cham=5, seed=8)
    rect(slot, 6, 6, 38, 38, hx('0b0d14')); rect(slot, 6, 6, 38, 8, hx('040508')); rect(slot, 6, 6, 8, 38, hx('040508'))
    rect(slot, 6, 36, 38, 38, hx('2b3350')); rect(slot, 36, 6, 38, 38, hx('2b3350'))
    im.paste(slot, (0 if left else 14, 2)); return im
save(offhand(True), SPR+'hud/hotbar_offhand_left.png'); save(offhand(False), SPR+'hud/hotbar_offhand_right.png')

# ---------------- xp bar ----------------
def xpbar(progress):
    im = Image.new('RGBA', (364, 10), (0,0,0,0)); px = im.load()
    for y in range(10):
        for x in range(364):
            edge = min(x, 363-x)
            if edge + min(y, 9-y) < 2: continue
            border = y < 2 or y >= 8 or edge < 2
            notch = (x % 40) in (38, 39) and 2 <= x < 362
            if not progress:
                c = OUTL if border else (hx('2a3350') if notch else hx('10131c'))
                if border and y < 2: c = GOLD['sh']
            else:
                if border: c = hx('0e4a4a') if y >= 8 else hx('1f8f88')
                else: c = [TEAL['hi'], TEAL['mid'], TEAL['mid'], hx('37b8ab'), TEAL['lo'], TEAL['lo']][y-2]
                if notch: c = mix(c, hx('000000'), 0.35)
            px[x, y] = c
    return im
save(xpbar(False), SPR+'hud/experience_bar_background.png'); save(xpbar(True), SPR+'hud/experience_bar_progress.png')

# ---------------- hearts (gem-cut) ----------------
N = 18
def heart_mask():
    m = [[False]*N for _ in range(N)]
    for y in range(N):
        for x in range(N):
            u = (x + 0.5 - 9) / 7.1; v = (8.2 - (y + 0.5)) / 6.9
            if (u*u + v*v - 1)**3 - u*u*v*v*v <= 0: m[y][x] = True
    return m
HMASK = heart_mask()
def edge_of(m):
    e = [[False]*N for _ in range(N)]
    for y in range(N):
        for x in range(N):
            if m[y][x]:
                for (ax, ay) in ((1,0),(-1,0),(0,1),(0,-1)):
                    xx, yy = x+ax, y+ay
                    if not (0 <= xx < N and 0 <= yy < N) or not m[yy][xx]: e[y][x] = True
    return e
HEDGE = edge_of(HMASK)
HIN = [[HMASK[y][x] and not HEDGE[y][x] for x in range(N)] for y in range(N)]
HIN_EDGE = edge_of(HIN)

def heart_container(rim, fill):
    im = Image.new('RGBA', (N, N), (0,0,0,0)); px = im.load()
    for y in range(N):
        for x in range(N):
            if HEDGE[y][x]: px[x, y] = rim
            elif HMASK[y][x]: px[x, y] = fill
    return im
def heart_fill(p, half=False, hardcore=False, blink=False):
    im = Image.new('RGBA', (N, N), (0,0,0,0)); px = im.load()
    for y in range(N):
        for x in range(N):
            if not HIN[y][x] or (half and x >= 9): continue
            left = x < 9
            if y <= 5: c = p['hi'] if left else p['mid']
            elif y <= 9: c = p['mid'] if left else p['lo']
            elif y <= 12: c = p['lo'] if left else p['sh']
            else: c = p['sh']
            if x in (8, 9) and y >= 5: c = mix(c, p['sh'], 0.45)            # centre facet line
            if abs((x - 9)) == (y - 5) and y >= 6: c = mix(c, p['hi'], 0.35)   # V-cut facets
            if HIN_EDGE[y][x] and (y > 9 or not left): c = mix(c, hx('000000'), 0.28)
            if blink: c = mix(c, hx('ffffff'), 0.45)
            px[x, y] = c
    for (x, y) in ((4, 4), (5, 4), (4, 5), (3, 5)):
        if HIN[y][x]: px[x, y] = hx('ffffff')
    if hardcore:
        for (x, y) in ((5, 8), (6, 8), (5, 9), (6, 9), (11, 8), (12, 8), (11, 9), (12, 9)):
            if px[x, y][3] and not (half and x >= 9): px[x, y] = hx('16080a')
    return im
PAL = {
    '': dict(hi=hx('ff8f86'), mid=hx('e8323c'), lo=hx('b3182a'), sh=hx('6e0b1a')),
    'poisoned_': dict(hi=hx('c9e86a'), mid=hx('8fb53a'), lo=hx('5f8424'), sh=hx('354f12')),
    'withered_': dict(hi=hx('6b6570'), mid=hx('3f3a45'), lo=hx('28242e'), sh=hx('151218')),
    'frozen_': dict(hi=hx('e6fbff'), mid=hx('9bdcf2'), lo=hx('5aa7d1'), sh=hx('2f6a9c')),
    'absorbing_': dict(hi=hx('fff0a8'), mid=hx('f2c744'), lo=hx('c48f1f'), sh=hx('7d560f')),
}
H = SPR + 'hud/heart/'
save(heart_container(hx('0d090b'), hx('34262b', 235)), H+'container.png')
save(heart_container(hx('fff3c2'), hx('4a383d', 235)), H+'container_blinking.png')
save(heart_container(hx('0d090b'), hx('34262b', 235)), H+'container_hardcore.png')
save(heart_container(hx('fff3c2'), hx('4a383d', 235)), H+'container_hardcore_blinking.png')
for pre, p in PAL.items():
    for hc in ('', 'hardcore_'):
        for part in ('full', 'half'):
            for bl in ('', '_blinking'):
                save(heart_fill(p, part == 'half', bool(hc), bool(bl)), H + pre + hc + part + bl + '.png')
VEH = dict(hi=hx('ffd9a0'), mid=hx('e0913a'), lo=hx('a85f1c'), sh=hx('6b390d'))
save(heart_container(hx('0d090b'), hx('34262b', 235)), H+'vehicle_container.png')
save(heart_fill(VEH), H+'vehicle_full.png'); save(heart_fill(VEH, True), H+'vehicle_half.png')

# ---------------- armor (kite shield) ----------------
def shield(mode):
    im = Image.new('RGBA', (N, N), (0,0,0,0)); px = im.load()
    def inside(x, y):
        if y < 1 or y > 16: return False
        hw = 7.5 if y <= 8 else 7.5 - (y - 8) * 0.9
        return abs(x + 0.5 - 9) <= hw
    for y in range(N):
        for x in range(N):
            if not inside(x, y): continue
            edge = not all(inside(x+a, y+b) for a, b in ((1,0),(-1,0),(0,1),(0,-1)))
            left = x < 9
            steel = (mode == 'full') or (mode == 'half' and left)
            if edge: c = OUTL
            elif not steel: c = hx('2a2c34', 235)
            else:
                c = hx('d5dbe6') if left else hx('8e97a8')
                if y >= 10: c = mix(c, hx('30343f'), 0.35)
                if x in (8, 9) or y in (6, 7): c = GOLD['mid'] if left or x == 8 else GOLD['lo']
                if x in (8, 9) and y in (6, 7): c = TEAL['mid']
            px[x, y] = c
    return im
for m in ('full', 'half', 'empty'): save(shield(m), SPR+'hud/armor_%s.png' % m)

# ---------------- tooltip ----------------
bg = Image.new('RGBA', (100, 100), (0,0,0,0)); px = bg.load()
for y in range(8, 92):
    for x in range(8, 92):
        if (x in (8, 91)) and (y in (8, 91)): continue
        px[x, y] = hx('0d1019', 244)
save(bg, SPR+'tooltip/background.png', nine(100, 100, 9))
fr = Image.new('RGBA', (100, 100), (0,0,0,0)); px = fr.load()
for i in range(9, 91):
    t = (i - 9) / 81.0
    px[i, 9] = mix(GOLD['hi'], GOLD['mid'], t); px[i, 90] = mix(GOLD['lo'], GOLD['sh'], 1 - t)
    px[9, i] = mix(GOLD['hi'], GOLD['lo'], t); px[90, i] = mix(GOLD['mid'], GOLD['sh'], t)
for (x, y) in ((9, 9), (90, 9), (9, 90), (90, 90)): px[x, y] = TEAL['mid']
save(fr, SPR+'tooltip/frame.png', nine(100, 100, 10, True))

# ---------------- toasts (dark-text toasts are left vanilla on purpose) ----------------
t = frame(320, 64, cham=7, seed=9); gem(t, 7, 31, 6, TEAL); gem(t, 7, 32, 6, TEAL); gem(t, 312, 31, 6, TEAL); gem(t, 312, 32, 6, TEAL)
save(t, SPR+'toast/advancement.png')
save(frame(320, 128, cham=7, seed=10), SPR+'toast/system.png', nine(160, 64, {"left": 17, "top": 30, "right": 4, "bottom": 4}))

# ---------------- separators ----------------
def sep(top):
    im = Image.new('RGBA', (32, 2)); a, b = (GOLD['mid'][:3]+(170,), (0,0,0,190))
    rect(im, 0, 0, 32, 1, a if top else b); rect(im, 0, 1, 32, 2, b if top else a); return im
for n, tp in (('header_separator', True), ('footer_separator', False), ('inworld_header_separator', True), ('inworld_footer_separator', False)):
    save(sep(tp), GUI + n + '.png')


# ---------------- story items (custom item models, namespace shardthrone) ----------------
def item_model(name, img):
    save(img, 'assets/shardthrone/textures/item/%s.png' % name)
    for rel, body in (('assets/shardthrone/models/item/%s.json' % name, {"parent": "minecraft:item/generated", "textures": {"layer0": "shardthrone:item/%s" % name}}),
                      ('assets/shardthrone/items/%s.json' % name, {"model": {"type": "minecraft:model", "model": "shardthrone:item/%s" % name}})):
        fp = os.path.join(PACK, rel); os.makedirs(os.path.dirname(fp), exist_ok=True)
        with open(fp, 'w') as f: json.dump(body, f)

def post_bag():
    L = dict(hi=hx('cf9459'), mid=hx('a2683a'), lo=hx('774826'), sh=hx('4b2b15')); OL = hx('1c0f08')
    F = dict(hi=hx('b57a45'), mid=hx('8a552d'), lo=hx('65391d'), sh=hx('3f220f'))
    S = 32; im = Image.new('RGBA', (S, S), (0, 0, 0, 0)); px = im.load()
    def body(x, y):
        if not (4 <= x <= 27 and 11 <= y <= 28): return False
        cx = min(x - 4, 27 - x); cy = min(y - 11, 28 - y)
        return cx + cy >= 2
    def flap_edge(x): return 17 + 4.2 * (1 - ((x - 15.5) / 12.5) ** 2)
    def strap(x, y):
        if y > 12: return False
        u = (x - 15.5) / 9.5; v = (12.5 - y) / 9.5
        r = (u * u + v * v) ** 0.5
        return 0.80 <= r <= 1.04
    kind = {}
    for y in range(S):
        for x in range(S):
            if body(x, y): kind[(x, y)] = 'flap' if y <= flap_edge(x) else 'body'
            elif strap(x, y): kind[(x, y)] = 'strap'
    for (x, y), k in kind.items():
        nb = [kind.get((x + a, y + b)) for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))]
        if any(n is None for n in nb): px[x, y] = OL; continue
        if k == 'strap': px[x, y] = F['mid'] if x < 16 else F['lo']; continue
        p = F if k == 'flap' else L
        c = p['mid']
        if x <= 8 or y <= (13 if k == 'flap' else 0): c = p['hi']
        if x >= 22: c = p['lo']
        if k == 'body' and y >= 25: c = p['lo'] if x < 22 else p['sh']
        if k == 'flap':
            e = flap_edge(x)
            if y > e - 1: c = F['sh']                       # flap lip shadow
            elif y > e - 3 and (x % 2 == 0) and y == int(e - 2): c = hx('e8c58f')   # stitching
        elif y <= flap_edge(x) + 2: c = L['sh'] if x >= 9 else L['lo']   # shadow under the flap
        px[x, y] = c
    # buckle strap + gold buckle with a shard
    rect(im, 14, 13, 18, 19, F['sh']); rect(im, 15, 13, 17, 19, F['lo'])
    rect(im, 12, 18, 20, 26, OL); rect(im, 13, 19, 19, 25, GOLD['mid']); rect(im, 13, 19, 19, 20, GOLD['hi']); rect(im, 13, 19, 14, 25, GOLD['hi'])
    rect(im, 13, 24, 19, 25, GOLD['lo']); rect(im, 18, 20, 19, 25, GOLD['lo'])
    rect(im, 15, 21, 17, 23, TEAL['mid']); px[15, 21] = TEAL['hi']; px[16, 22] = TEAL['lo']
    return im
item_model('post_bag', post_bag())

# ---------------- pack icon + meta ----------------
ic = frame(64, 64, cham=10, seed=11)
gem(ic, 31, 31, 18, TEAL); gem(ic, 32, 32, 18, TEAL)
px = ic.load()
for (x, y) in ((30,18),(31,22),(29,26),(32,30),(30,34),(33,38),(31,42),(32,46)):   # the sundering crack
    rect(ic, x, y, x+2, y+4, OUTL)
save(up2(ic), 'pack.png')
meta = {"pack": {"description": {"text": "Shardthrone  \u2666  realm interface", "color": "gold"},
                 "pack_format": 97, "supported_formats": [34, 120], "min_format": 34, "max_format": 120}}
with open(os.path.join(PACK, 'pack.mcmeta'), 'w') as f: json.dump(meta, f, indent=1)

zp = os.path.join(OUT, 'Shardthrone-Pack-1.1.zip')
with zipfile.ZipFile(zp, 'w', zipfile.ZIP_DEFLATED) as z:
    for root, _, files in sorted(os.walk(PACK)):
        for fn in sorted(files):
            full = os.path.join(root, fn)
            zi = zipfile.ZipInfo(os.path.relpath(full, PACK).replace(os.sep, '/'), date_time=(2026, 12, 24, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED; zi.external_attr = 0o644 << 16
            z.writestr(zi, open(full, 'rb').read())
print(zp, os.path.getsize(zp), hashlib.sha1(open(zp, 'rb').read()).hexdigest())
