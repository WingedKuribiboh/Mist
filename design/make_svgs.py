"""Generates the Mist UI screens as 1920x1080 SVGs (the Flip 2's native size) for import into Adobe XD.

Sizes follow the app: 1dp = 2.25px. Colours and radii match Theme.kt and Design.kt.
Run: python make_svgs.py   (writes ./svg/*.svg)
"""
import os
from xml.sax.saxutils import escape

BG, BG_TOP, PANEL, CARD = "#0E141B", "#1B2838", "#171D25", "#23303F"
ACCENT, ACCENT_DEEP, TEXT, DIM = "#66C0F4", "#1A9FFF", "#E8EEF3", "#8F98A0"
FONT = "Roboto, Arial, sans-serif"
W, H = 1920, 1080
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "svg")

COVERS = [
    ("#d9a21b", "#7a3b10", "Pokémon\nHeartGold"), ("#2e5f2a", "#0f2a14", "Soul Sacrifice\nDelta"),
    ("#e2701e", "#8c2b0b", "Pokémon\nFireRed"), ("#6f6f7a", "#2c2c34", "Zelda\nTwilight Princess"),
    ("#1f4fa8", "#0b1d44", "Mario Kart\nDS"), ("#b0273a", "#4a0d18", "One Finger\nDeath Punch"),
    ("#3a8f7d", "#0f3a33", "Plants vs.\nZombies"), ("#7b4fc4", "#2a1458", "Batman 2"),
    ("#c8b03a", "#5a4a10", "Petz\nCatz 2"), ("#2f7fb8", "#0c2f4a", "Harry\nPotter"),
]


class Svg:
    def __init__(self):
        self.parts, self.defs, self.n = [], [], 0

    def gradient(self, stops, vertical=True, horizontal=False):
        self.n += 1
        gid = f"g{self.n}"
        x2, y2 = ("1", "0") if horizontal else ("0", "1")
        s = "".join(f'<stop offset="{o}" stop-color="{c}" stop-opacity="{a}"/>' for o, c, a in stops)
        self.defs.append(f'<linearGradient id="{gid}" x1="0" y1="0" x2="{x2}" y2="{y2}">{s}</linearGradient>')
        return f"url(#{gid})"

    def rect(self, x, y, w, h, fill, r=0, stroke=None, sw=0, opacity=1, name=None):
        x, y, w, h, r = (round(v, 1) for v in (x, y, w, h, r))
        st = f' stroke="{stroke}" stroke-width="{sw}"' if stroke else ""
        op = f' fill-opacity="{opacity}"' if opacity != 1 else ""
        idp = f' id="{name}"' if name else ""
        rr = f' rx="{r}"' if r else ""
        self.parts.append(f'<rect{idp} x="{x}" y="{y}" width="{w}" height="{h}"{rr} fill="{fill}"{op}{st}/>')

    def text(self, x, y, s, size, fill=TEXT, weight=400, anchor="start", italic=False, spacing=0, opacity=1):
        lines = s.split("\n")
        style = ' font-style="italic"' if italic else ""
        ls = f' letter-spacing="{spacing}"' if spacing else ""
        op = f' fill-opacity="{opacity}"' if opacity != 1 else ""
        for i, line in enumerate(lines):
            ta = f' text-anchor="{anchor}"' if anchor != "start" else ""
            fw = f' font-weight="{weight}"' if weight != 400 else ""
            self.parts.append(
                f'<text x="{round(x, 1)}" y="{round(y + i * size * 1.2, 1)}" font-family="Segoe UI" font-size="{size}"{fw} '
                f'fill="{fill}"{ta}{style}{ls}{op}>{escape(line)}</text>'
            )

    def save(self, name):
        os.makedirs(OUT, exist_ok=True)
        body = "\n".join(self.parts)
        defs = "<defs>" + "".join(self.defs) + "</defs>"
        svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">'
               f'{defs}\n{body}\n</svg>')
        with open(os.path.join(OUT, name + ".svg"), "w", encoding="utf-8") as f:
            f.write(svg)


# ---- shared pieces ----

def backdrop(s, hero=None):
    s.rect(0, 0, W, H, s.gradient([(0, BG_TOP, 1), (1, BG, 1)]))
    if hero:
        s.rect(0, 0, W, 780, hero)
        s.rect(0, 0, W, 780, s.gradient([(0, BG, 0.25), (0.45, BG, 0.3), (1, BG, 1)]))


def top_bar(s, title):
    if title:
        s.text(43, 58, title.upper(), 28, TEXT, 700, spacing=4)
    s.rect(1635, 18, 244, 60, "#000000", 30, opacity=0.6)
    s.text(1757, 57, "100%   11:45 AM", 26, "#FFFFFF", 500, anchor="middle")


def hint_bar(s, text):
    s.rect(0, 1012, W, 68, "#000000", opacity=0.35)
    s.text(41, 1054, text, 22, DIM)


def pill(s, x, y, w, label, fill=CARD, color=TEXT, h=68, focused=False, size=26):
    if focused:
        s.rect(x - 8, y - 8, w + 16, h + 16, ACCENT_DEEP, (h + 16) / 2, opacity=0.25)
    s.rect(x, y, w, h, ACCENT_DEEP if focused else fill, h / 2, stroke=ACCENT if focused else None, sw=4)
    s.text(x + w / 2, y + h / 2 + 9, label, size, color, 400, anchor="middle")
    return x + w + 22


def glow(s, x, y, w, h, r=18):
    # Rings are clamped to the screen so every group is exactly 1920x1080 when pasted.
    for i in range(4, 0, -1):
        g = i * 11
        x0, y0, x1, y1 = max(0, x - g), max(0, y - g), min(W, x + w + g), min(H, y + h + g)
        s.rect(x0, y0, x1 - x0, y1 - y0, ACCENT_DEEP, r + g, opacity=0.09)
    s.rect(x - 2, y - 2, w + 4, h + 4, "none", r + 2, stroke=ACCENT, sw=4)


def cover(s, x, y, w, h, idx, focused=False):
    c1, c2, title = COVERS[idx % len(COVERS)]
    if focused:
        glow(s, x, y, w, h, 14)
    s.rect(x, y, w, h, s.gradient([(0, c1, 1), (1, c2, 1)]), 14)
    s.text(x + w / 2, y + h / 2 - 8, title, 30, "#FFFFFF", 800, anchor="middle")


def page_indicator(s, y, titles, active, x=41):
    for i, t in enumerate(titles):
        if i == active:
            s.text(x, y, t, 31, "#FFFFFF", 600)
            x += len(t) * 17 + 36
        else:
            s.text(x, y, t, 29, TEXT, 400, opacity=0.55)
            x += len(t) * 16 + 36
    if active < len(titles) - 1:
        s.text(x, y - 3, "▼", 20, ACCENT)


HINT_HOME = "A Play    Y Options    HOME Menu    START Settings"

# ---- screens ----


def home(page):
    s = Svg()
    hero = s.gradient([(0, "#c88a2a", 1), (0.5, "#8a5a98", 1), (1, "#4b3a7a", 1)])
    backdrop(s, hero if page == 0 else None)
    top_bar(s, "")
    if page == 0:
        s.text(41, 210, "Pokémon", 110, "#FFD23F", 900, italic=True)
        s.text(46, 330, "HEARTGOLD", 72, "#C8501E", 900)
        titles, label = ["Recent", "Recently added", "Favorites"], 0
    else:
        s.text(41, 250, "Mock Quest", 56, TEXT, 700)
        titles, label = ["Recent", "Recently added", "Favorites"], 1
    page_indicator(s, 465, titles, label)
    if page == 0:
        # The most recent game is a wide capsule.
        glow(s, 41, 495, 933, 405, 14)
        s.rect(41, 495, 933, 405, s.gradient([(0, "#c88a2a", 1), (0.5, "#8a5a98", 1), (1, "#4b3a7a", 1)]), 14)
        s.rect(41, 697, 933, 203, s.gradient([(0, "#000000", 0), (1, "#000000", 0.8)]), 14)
        s.text(70, 868, "Pokémon HeartGold", 34, "#FFFFFF", 700)
        for i in range(1, 4):
            cover(s, 41 + 933 + 27 + (i - 1) * 320, 495, 293, 405, i + 1)
    else:
        for i in range(5):
            cover(s, 41 + i * 320, 495, 293, 405, i + 3, focused=(i == 0))
    pill(s, 41, 930, 322, "Showing: Everything")
    hint_bar(s, HINT_HOME)
    s.save("01-home" if page == 0 else "02-home-recently-added")


def sidebar():
    s = Svg()
    backdrop(s)
    top_bar(s, "Home")
    s.rect(0, 0, W, H, "#000000", opacity=0.55)
    s.rect(0, 0, 428, H, PANEL)
    s.text(214, 140, "MIST", 58, TEXT, 900, anchor="middle", spacing=12)
    items = ["Home", "Library", "Discord", "Store", "Settings"]
    for i, name in enumerate(items):
        y = 230 + i * 120
        focused = i == 0
        if focused:
            glow(s, 22, y, 384, 100, 18)
            s.rect(22, y, 384, 100, ACCENT_DEEP, 18)
        s.rect(54, y + 32, 36, 36, "#FFFFFF" if focused else DIM, 8)
        s.text(116, y + 64, name, 32, TEXT)
    hint_bar(s, HINT_HOME)
    s.save("03-sidebar")


def library():
    s = Svg()
    backdrop(s, s.gradient([(0, "#2d3a8c", 1), (1, "#0e141b", 1)]))
    top_bar(s, "Library")
    x = 41
    tabs = [("All Games", ACCENT, "#0E141B", 175), ("Favorites", CARD, TEXT, 163), ("Android", "#2a8a5a", TEXT, 140),
            ("Apps", "#3b4b5c", TEXT, 108), ("GAME BOY ADVANCE", "#3b2a78", TEXT, 285), ("Nintendo DS", "#6b7480", TEXT, 183),
            ("GAMECUBE", "#3b3a80", TEXT, 215), ("Wii", "#14507a", TEXT, 95), ("PlayStation 2", "#102a66", TEXT, 210)]
    for label, fill, color, w in tabs:
        s.rect(x, 101, w, 68, fill, 34)
        s.text(x + w / 2, 144, label, 26, color, 600 if label == "All Games" else 400, anchor="middle")
        x += w + 15
    x = 41
    for label, w in [("Sort: Name", 184), ("Search", 128), ("Menu", 125)]:
        x = pill(s, x, 188, w, label)
    s.text(x + 4, 230, "50 items", 24, DIM)
    s.text(1879, 230, "Pokémon - HeartGold Version", 28, TEXT, anchor="end")
    for row in range(2):
        for col in range(7):
            cover(s, 41 + col * 267, 288 + row * 360, 240, 333, row * 7 + col, focused=(row == 0 and col == 0))
    hint_bar(s, "A Play    Y Options    X Sort    L/R Category    START Menu    SELECT Search    HOME Menu")
    s.save("04-library")


def settings():
    s = Svg()
    backdrop(s)
    top_bar(s, "Settings")
    s.text(41, 158, "Home screen", 28, ACCENT, 600, spacing=1)
    rows = [("Recents filter", "Everything"), ("Show emulators in recents", "Off"), ("Recents go back", "30 days"),
            ("Maximum recents", "20"), ("Recently added row", "On"), ("Favorites row", "On"), ("Hidden items", "11")]
    for i, (label, value) in enumerate(rows):
        y = 190 + i * 103
        focused = i == 0
        if focused:
            glow(s, 38, y, 1844, 92, 16)
        s.rect(41, y, 1838, 92, ACCENT_DEEP if focused else CARD, 16)
        s.text(73, y + 58, label, 32, TEXT)
        s.text(1846, y + 58, value, 29, TEXT, anchor="end", opacity=0.7)
    s.text(41, 958, "Library", 28, ACCENT, 600, spacing=1)
    hint_bar(s, "A Select    B Back    HOME Menu")
    s.save("05-settings")


def discord():
    s = Svg()
    backdrop(s)
    top_bar(s, "Discord")
    s.text(960, 470, "Discord", 54, TEXT, 700, anchor="middle")
    s.text(960, 530, "Chat here runs Discord's web app inside Mist. Press B to come back to this screen.", 28, DIM, anchor="middle")
    for x, w, label, focused in [(560, 330, "Chat here", True), (910, 450, "Open Discord app", False)]:
        if focused:
            glow(s, x, 580, w, 100, 50)
        s.rect(x, 580, w, 100, ACCENT_DEEP if focused else CARD, 50, stroke=ACCENT if focused else None, sw=4)
        s.text(x + w / 2, 640, label, 32, TEXT, anchor="middle")
    hint_bar(s, "A Select    B Back to this screen    HOME Menu")
    s.save("06-discord")


def store_banner(s, title, subtitle, summary=""):
    s.rect(0, 96, W, 337, s.gradient([(0, "#2a3a55", 1), (1, BG, 1)]))
    s.rect(0, 96, W, 337, s.gradient([(0, BG, 0.92), (0.65, BG, 0.35), (1, BG, 0)], horizontal=True))
    s.text(41, 240, title, 58, TEXT, 700)
    s.text(41, 296, subtitle, 31, ACCENT, 600, spacing=1)
    if summary:
        s.text(41, 346, summary, 27, TEXT, opacity=0.8)


def store_main():
    s = Svg()
    backdrop(s)
    top_bar(s, "Store")
    store_banner(s, "Pokémon Diamond Version", "Nintendo DS  •  65 MB",
                 "Pokémon Diamond Version and Pearl Version are role-playing games developed by Game Freak.")
    page_indicator(s, 468, ["Recently added", "Platforms", "Collections"], 0)
    # Recently added are wide capsules.
    for i in range(3):
        x, y, w, h = 41 + i * 567, 521, 540, 252
        c1, c2, title = COVERS[i % len(COVERS)]
        if i == 0:
            glow(s, x, y, w, h, 14)
        s.rect(x, y, w, h, s.gradient([(0, c1, 1), (1, c2, 1)]), 14)
        s.rect(x, y + 126, w, 126, s.gradient([(0, "#000000", 0), (1, "#000000", 0.8)]), 14)
        s.text(x + 22, y + h - 20, title, 30, "#FFFFFF", 700)
    pill(s, 41, 930, 139, "Search")
    pill(s, 202, 930, 132, "Server")
    hint_bar(s, "A Download    B Back    HOME Menu")
    s.save("07-store-recently-added")


def store_platforms():
    s = Svg()
    backdrop(s)
    top_bar(s, "Store")
    store_banner(s, "Game Boy Color", "6 games")
    page_indicator(s, 468, ["Recently added", "Platforms", "Collections"], 1)
    tiles = [("GAME BOY", "#6a7a12", True), ("GAME BOY\nADVANCE", "#3b2a78", False), ("GAME BOY\nCOLOR", "#1b7a70", False),
             ("NINTENDO DS", "#555a62", False), ("SUPER NINTENDO", "#6b4d8f", False), ("SEGA GENESIS", "#222831", False)]
    # Platforms sit on a grid: three columns, rows scroll.
    for i, (name, color, focused) in enumerate(tiles):
        x, y, w, h = 41 + (i % 3) * 614, 521 + (i // 3) * 262, 590, 250
        if focused:
            glow(s, x, y, w, h, 20)
        s.rect(x, y, w, h, s.gradient([(0, color, 1), (1, "#0a0a0a", 1)], horizontal=True), 20)
        s.text(x + 32, y + 118, name, 38, "#FFFFFF", 900, italic=True)
        s.text(x + 32, y + 210, ["4 games", "9 games", "6 games", "12 games", "8 games", "5 games"][i], 26, "#FFFFFF", opacity=0.75)
        for k in range(3):
            c1, c2, _ = COVERS[(i + k) % len(COVERS)]
            s.rect(x + 370 + k * 54, y + 52 + (k - 1) * 4, 117, 166, s.gradient([(0, c1, 1), (1, c2, 1)]), 10)
    pill(s, 41, 930, 139, "Search")
    pill(s, 202, 930, 132, "Server")
    hint_bar(s, "A Download    B Back    HOME Menu")
    s.save("08-store-platforms")


def store_grid():
    s = Svg()
    backdrop(s)
    top_bar(s, "Store")
    s.text(41, 175, "Game Boy", 50, TEXT, 700)
    x = pill(s, 1600, 110, 139, "Search")
    pill(s, 1760, 110, 119, "Store")
    for i in range(4):
        cover(s, 41 + i * 311, 210, 284, 394, i, focused=(i == 0))
    hint_bar(s, "A Download    B Back    HOME Menu")
    s.save("09-store-platform-grid")


if __name__ == "__main__":
    home(0)
    home(1)
    sidebar()
    library()
    settings()
    discord()
    store_main()
    store_platforms()
    store_grid()
    print("wrote", len(os.listdir(OUT)), "files to", OUT)
