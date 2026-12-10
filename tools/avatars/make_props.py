#!/usr/bin/env python3
"""
Generate the miniature office furniture (.glb) for the desk scene.

Same toy look as make_avatars.py: rounded, chunky shapes in flat matte colors.
Sizes are in "design" meters next to a ~0.2 m figure (the app shrinks the
whole office by OfficeLayout.SCENE_SCALE). Every model sits on y = 0 and its
front faces +Z (the wearer). Usage:
  python3 tools/avatars/make_props.py            # writes android/src/main/assets/props/*.glb
"""
import argparse
import math
from pathlib import Path

from make_avatars import Gltf, box, cylinder, sphere, hexrgb, quat, ROOT

C = {k: hexrgb(v) for k, v in {
    "wood": "#C99A6B", "wood_dark": "#8B5E3C", "metal": "#9AA3AE", "metal_dark": "#4B5563",
    "white": "#F5F5F0", "screen": "#7DD3FC", "bezel": "#1F2937", "seat": "#2F6FB0",
    "cork": "#C8915A", "frame": "#7A5230", "water": "#5DADE2", "red": "#E74C3C", "blue": "#3B82F6",
    "pot": "#C0643C", "leaf": "#3E9B4F", "leaf2": "#5CBF6A", "carpet": "#7C8794", "wall": "#E7E2D6",
    "trim": "#B8AE9C", "yellow": "#FDE047", "pink": "#F9A8D4", "green": "#86EFAC", "sky": "#93C5FD",
    "mug": "#FFFFFF", "coffee": "#3E2723", "machine": "#2D2D2D", "marker": "#2563EB",
}.items()}


def rounded_slab(g, name, parent, w, h, d, color, t, edge=0.004, **mat):
    """A box with soft, rounded long edges: the toy look of the avatars."""
    g.part(name, parent, box(w - 2 * edge, h, d), color, t=t, **mat)
    g.part(name + "_x", parent, box(w, h - 2 * edge if h > 3 * edge else h, d - 2 * edge), color, t=t, **mat)
    for sx in (-1, 1):
        for sz in (-1, 1):
            g.part(f"{name}_c{sx}{sz}", parent, cylinder(edge, h - 0.0005, seg=10), color,
                   t=(t[0] + sx * (w / 2 - edge), t[1], t[2] + sz * (d / 2 - edge)), **mat)


def leg(g, name, parent, x, z, h, color, r=0.0035):
    g.part(name, parent, cylinder(r, h, seg=10), color, t=(x, h / 2, z))


def workstation():
    """Desk in front of the figure (toward +Z), chair behind, monitor off to the side so the bot stays visible."""
    g = Gltf(); g.node("ws")
    top_y, w, d, cz = 0.062, 0.15, 0.085, 0.05
    rounded_slab(g, "top", "ws", w, 0.008, d, C["wood"], (0, top_y, cz))
    for i, (x, z) in enumerate([(-w / 2 + 0.01, cz - d / 2 + 0.01), (w / 2 - 0.01, cz - d / 2 + 0.01),
                                (-w / 2 + 0.01, cz + d / 2 - 0.01), (w / 2 - 0.01, cz + d / 2 - 0.01)]):
        leg(g, f"leg{i}", "ws", x, z, top_y - 0.004, C["metal_dark"])
    g.part("modesty", "ws", box(w - 0.02, 0.035, 0.004), C["wood_dark"], t=(0, top_y - 0.024, cz + d / 2 - 0.006))
    # monitor on the right, turned toward the figure
    yaw = quat((0, 1, 0), 150)
    g.node("mon", "ws", t=(0.048, top_y + 0.004, cz + 0.012), r=yaw)
    g.part("mon_base", "mon", cylinder(0.011, 0.003, seg=16), C["metal_dark"], t=(0, 0.0015, 0))
    g.part("mon_neck", "mon", box(0.004, 0.022, 0.004), C["metal_dark"], t=(0, 0.013, 0))
    g.part("mon_bezel", "mon", box(0.056, 0.036, 0.004), C["bezel"], t=(0, 0.04, 0))
    g.part("mon_screen", "mon", box(0.05, 0.03, 0.001), C["screen"], t=(0, 0.04, 0.0022), emissive=[0.18, 0.45, 0.6])
    # keyboard, mug, paper
    g.part("kbd", "ws", box(0.045, 0.003, 0.014), C["bezel"], t=(-0.005, top_y + 0.0055, cz - 0.022))
    g.part("mug", "ws", cylinder(0.0055, 0.011, seg=12), C["mug"], t=(-0.055, top_y + 0.0095, cz + 0.01))
    g.part("mug_coffee", "ws", cylinder(0.0048, 0.001, seg=12), C["coffee"], t=(-0.055, top_y + 0.0145, cz + 0.01))
    g.part("paper", "ws", box(0.022, 0.0015, 0.03), C["white"], t=(-0.035, top_y + 0.0048, cz + 0.022), r=quat((0, 1, 0), 12))
    # chair behind the figure
    g.node("chair", "ws", t=(0, 0, -0.04))
    g.part("ch_seat", "chair", cylinder(0.022, 0.007, seg=18), C["seat"], t=(0, 0.04, 0))
    g.part("ch_back", "chair", box(0.04, 0.045, 0.008), C["seat"], t=(0, 0.068, -0.022))
    g.part("ch_post", "chair", cylinder(0.003, 0.034, seg=8), C["metal_dark"], t=(0, 0.02, 0))
    for i in range(5):
        a = i / 5 * 2 * math.pi
        g.part(f"ch_foot{i}", "chair", box(0.02, 0.003, 0.004), C["metal_dark"],
               t=(math.cos(a) * 0.01, 0.003, math.sin(a) * 0.01), r=quat((0, 1, 0), -math.degrees(a)))
    return g


def floor():
    g = Gltf(); g.node("floor")
    g.part("carpet", "floor", box(1.0, 0.004, 1.0), C["carpet"], t=(0, 0.002, 0), rough=0.95)
    g.part("rug", "floor", box(0.5, 0.0012, 0.4), hexrgb("#9AA5B1"), t=(0, 0.0046, 0.05), rough=0.95)
    return g


def wall():
    """Unit-wide low back wall; the app stretches X to the office width."""
    g = Gltf(); g.node("wall")
    g.part("panel", "wall", box(1.0, 0.15, 0.012), C["wall"], t=(0, 0.075, 0))
    g.part("base", "wall", box(1.0, 0.012, 0.016), C["trim"], t=(0, 0.006, 0.001))
    g.part("cap", "wall", box(1.0, 0.006, 0.018), C["trim"], t=(0, 0.153, 0))
    return g


def cooler():
    g = Gltf(); g.node("cooler")
    rounded_slab(g, "body", "cooler", 0.036, 0.07, 0.034, C["white"], (0, 0.035, 0))
    g.part("tray", "cooler", box(0.02, 0.003, 0.008), C["metal"], t=(0, 0.03, 0.019))
    g.part("tap_hot", "cooler", box(0.005, 0.006, 0.006), C["red"], t=(-0.006, 0.05, 0.019))
    g.part("tap_cold", "cooler", box(0.005, 0.006, 0.006), C["blue"], t=(0.006, 0.05, 0.019))
    g.part("bottle", "cooler", cylinder(0.016, 0.034, seg=24), C["water"], t=(0, 0.093, 0), rough=0.2)
    g.part("bottle_top", "cooler", sphere(0.016, seg=20, rings=10, sy=0.45), C["water"], t=(0, 0.11, 0), rough=0.2)
    g.part("cups", "cooler", cylinder(0.004, 0.02, seg=10, r_top=0.005), C["white"], t=(0.022, 0.05, 0.005))
    return g


def coffee():
    g = Gltf(); g.node("coffee")
    rounded_slab(g, "counter", "coffee", 0.1, 0.055, 0.042, C["wood"], (0, 0.0275, 0))
    g.part("doors", "coffee", box(0.094, 0.04, 0.002), C["wood_dark"], t=(0, 0.026, 0.021))
    rounded_slab(g, "machine", "coffee", 0.03, 0.04, 0.026, C["machine"], (-0.022, 0.075, -0.002))
    g.part("light", "coffee", sphere(0.002, seg=8, rings=6), C["red"], t=(-0.012, 0.088, 0.0115), emissive=[0.9, 0.1, 0.1])
    g.part("pot", "coffee", cylinder(0.008, 0.016, seg=14), C["coffee"], t=(-0.022, 0.063, 0.006), rough=0.3)
    for i, x in enumerate((0.012, 0.028)):
        g.part(f"mug{i}", "coffee", cylinder(0.0055, 0.011, seg=12), [C["mug"], C["sky"]][i], t=(x, 0.0605, 0.004))
    g.part("sugar", "coffee", cylinder(0.006, 0.012, seg=12), C["white"], t=(0.04, 0.061, -0.01))
    return g


def easel(g, parent, w, h, y0):
    for sx in (-1, 1):
        g.part(f"leg{sx}", parent, box(0.004, y0 + h, 0.004), C["metal_dark"], t=(sx * (w / 2 - 0.004), (y0 + h) / 2, -0.004))
        g.part(f"foot{sx}", parent, box(0.006, 0.003, 0.03), C["metal_dark"], t=(sx * (w / 2 - 0.004), 0.0015, 0))


def whiteboard():
    g = Gltf(); g.node("wb")
    w, h, y0 = 0.17, 0.095, 0.05
    easel(g, "wb", w, h, y0)
    g.part("frame", "wb", box(w, h, 0.005), C["metal"], t=(0, y0 + h / 2, 0))
    g.part("board", "wb", box(w - 0.008, h - 0.008, 0.001), C["white"], t=(0, y0 + h / 2, 0.003), rough=0.3)
    g.part("tray", "wb", box(w - 0.02, 0.003, 0.008), C["metal"], t=(0, y0 + 0.002, 0.006))
    lines = [(-0.05, 0.075, 0.06, "marker"), (-0.045, 0.062, 0.05, "red"), (-0.05, 0.049, 0.04, "marker"),
             (0.035, 0.07, 0.05, "leaf"), (0.04, 0.056, 0.03, "leaf")]
    for i, (x, y, l, c) in enumerate(lines):
        g.part(f"line{i}", "wb", box(l, 0.0025, 0.0008), C[c], t=(x + l / 2 - 0.02, y0 + y - 0.02, 0.0038))
    # a little bar chart
    for i, bh in enumerate((0.012, 0.02, 0.028)):
        g.part(f"bar{i}", "wb", box(0.006, bh, 0.0008), C["blue"], t=(0.03 + i * 0.01, y0 + 0.012 + bh / 2, 0.0038))
    g.part("marker", "wb", cylinder(0.0018, 0.014, seg=8), C["marker"], t=(0.02, y0 + 0.006, 0.007), r=quat((0, 0, 1), 90))
    return g


def bulletin():
    g = Gltf(); g.node("bb")
    w, h, y0 = 0.12, 0.08, 0.055
    easel(g, "bb", w, h, y0)
    g.part("frame", "bb", box(w, h, 0.006), C["frame"], t=(0, y0 + h / 2, 0))
    g.part("cork", "bb", box(w - 0.01, h - 0.01, 0.002), C["cork"], t=(0, y0 + h / 2, 0.003), rough=0.95)
    notes = [(-0.035, 0.06, "yellow", 8), (-0.008, 0.055, "pink", -6), (0.025, 0.062, "sky", 4),
             (-0.03, 0.028, "green", -10), (0.005, 0.024, "white", 5), (0.034, 0.03, "yellow", -4)]
    for i, (x, y, c, rot) in enumerate(notes):
        g.part(f"note{i}", "bb", box(0.02, 0.02, 0.0008), C[c], t=(x, y0 + y - 0.005, 0.0045), r=quat((0, 0, 1), rot))
        g.part(f"pin{i}", "bb", sphere(0.0016, seg=8, rings=6), C["red"], t=(x, y0 + y + 0.003, 0.0055))
    return g


def table():
    g = Gltf(); g.node("tbl")
    top = 0.055
    g.part("top", "tbl", cylinder(0.05, 0.007, seg=28), C["wood"], t=(0, top, 0), s=(2.2, 1, 1))
    g.part("post", "tbl", cylinder(0.006, top, seg=12), C["metal_dark"], t=(0, top / 2, 0))
    g.part("foot", "tbl", cylinder(0.025, 0.004, seg=20), C["metal_dark"], t=(0, 0.002, 0))
    for i, x in enumerate((-0.07, 0.0, 0.07)):
        for sz in (-1, 1):
            g.part(f"chair{i}{sz}", "tbl", cylinder(0.014, 0.006, seg=14), C["seat"], t=(x, 0.035, sz * 0.07))
            g.part(f"chairb{i}{sz}", "tbl", box(0.026, 0.03, 0.005), C["seat"], t=(x, 0.055, sz * 0.084))
            g.part(f"chairp{i}{sz}", "tbl", cylinder(0.0025, 0.032, seg=8), C["metal_dark"], t=(x, 0.016, sz * 0.07))
    g.part("laptop", "tbl", box(0.03, 0.002, 0.02), C["bezel"], t=(0.03, top + 0.0045, 0))
    g.part("notepad", "tbl", box(0.018, 0.0015, 0.024), C["yellow"], t=(-0.04, top + 0.004, 0.01))
    return g


def plant():
    g = Gltf(); g.node("plant")
    g.part("pot", "plant", cylinder(0.016, 0.03, seg=18, r_top=0.02), C["pot"], t=(0, 0.015, 0))
    g.part("soil", "plant", cylinder(0.018, 0.002, seg=18), C["coffee"], t=(0, 0.03, 0))
    blobs = [(0, 0.055, 0, 0.022, "leaf"), (-0.014, 0.045, 0.006, 0.015, "leaf2"), (0.013, 0.048, -0.005, 0.016, "leaf2"),
             (0.004, 0.072, 0.004, 0.014, "leaf2")]
    for i, (x, y, z, r, c) in enumerate(blobs):
        g.part(f"leaf{i}", "plant", sphere(r, seg=16, rings=10), C[c], t=(x, y, z))
    return g


def cabinet():
    g = Gltf(); g.node("cab")
    rounded_slab(g, "body", "cab", 0.045, 0.075, 0.04, C["metal"], (0, 0.0375, 0), metal=0.3, rough=0.5)
    for i in range(3):
        y = 0.014 + i * 0.024
        g.part(f"drawer{i}", "cab", box(0.039, 0.02, 0.002), hexrgb("#B0B8C2"), t=(0, y, 0.0205))
        g.part(f"handle{i}", "cab", box(0.014, 0.003, 0.004), C["metal_dark"], t=(0, y + 0.004, 0.0225))
        g.part(f"label{i}", "cab", box(0.01, 0.005, 0.0008), C["white"], t=(0, y - 0.004, 0.0215))
    g.part("binder", "cab", box(0.008, 0.02, 0.016), C["red"], t=(-0.01, 0.085, 0))
    g.part("binder2", "cab", box(0.008, 0.02, 0.016), C["blue"], t=(0.0, 0.085, 0))
    return g


MODELS = {"workstation": workstation, "floor": floor, "wall": wall, "cooler": cooler, "coffee": coffee,
          "whiteboard": whiteboard, "bulletin": bulletin, "table": table, "plant": plant, "cabinet": cabinet}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(ROOT / "android/src/main/assets/props"))
    out = Path(ap.parse_args().out)
    out.mkdir(parents=True, exist_ok=True)
    for name, build in MODELS.items():
        g = build()
        dest = out / f"{name}.glb"
        g.write(dest)
        print(f"{dest.name}: {dest.stat().st_size // 1024} KB, {len(g.j['meshes'])} meshes")


if __name__ == "__main__":
    main()
