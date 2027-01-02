"""Export the supplied Blockbench meshes and local collision boxes. Item sprites are maintained separately.
Usage: python blockbench/aircraft.py <folder with .bbmodel files>  (NumPy, Pillow)
Without a folder only the hitboxes in native/src/wing_parts.rs are rebuilt, from the exported OBJ files.
Dimensions in blocks: darts.ua/products, war-sanctions.gur.gov.ua/ru/page-molniya/components
and /ru/page-geran-4/, missilethreat.csis.org/missile/shahed-131-and-136/.
"""
import base64
import io
import json
from pathlib import Path
import sys

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/kvn"
# span, length, vertical shaft, direction of the nose in the source file
SIZES = {
    "darts": (1.92, 1.52, 6.76, 1),
    "darts_twin": (1.92, 1.52, 6.76, 1),
    "molniya_1_lite": (1.76, 1.48, 4., 1),
    "geran_2": (3., 3.5, 14.5, -1),
    # Same in-game planform dimensions as Geran-2, retaining its own vertical pivot.
    "geran_4": (3., 3.5, 8., -1),
}
# In-world enlargement of the supplied models. Keep the rail and held item sizes unchanged.
WORLD_SCALE = {"darts": 2, "darts_twin": 2, "molniya_1_lite": 2, "geran_2": 1.5, "geran_4": 1.5}
SOURCES = {
    "DARTS": "darts", "DARTS-Twin": "darts_twin", "Molniya-1-Lite": "molniya_1_lite",
    "Geran-2": "geran_2", "Geran-4-M3T-Blend": "geran_4", "Geran-4-Platform-Cut": "geran_4_launcher",
}


def atlas(textures):
    # Pack the 43 16x16 materials into one sprite. Extrude the edges to protect mipmaps.
    tiles = [np.asarray(Image.open(io.BytesIO(base64.b64decode(t["source"].split(",")[1])))
                        .convert("RGBA")) for t in textures]
    h, w, _ = tiles[0].shape
    if len(tiles) == 1:
        return tiles[0], [(0, 0)]
    assert w == h == 16 and len(tiles) <= 64
    pixels = np.zeros((256, 256, 4), dtype=np.uint8)
    offsets = []
    for i, tile in enumerate(tiles):
        x, y = 32 * (i % 8), 32 * (i // 8)
        pixels[y:y+32, x:x+32] = np.pad(tile, ((8, 8), (8, 8), (0, 0)), "edge")
        offsets.append((x+8, y+8))
    return pixels, offsets


def saddle(kind, pixels):
    """Low pads in contact with the belly instead of the raised display stand."""
    boxes = [((0, -2.04, 10), (3.9, -1.83, .95))]
    shades = pixels[:, :, :3].astype(float)
    cost = np.linalg.norm(shades - [47, 53, 61], axis=2)
    cost[pixels[:, :, 3] != 255] = np.inf
    y, x = np.unravel_index(cost.argmin(), cost.shape)
    uv = [(x+.2, y+.2), (x+.8, y+.2), (x+.8, y+.8), (x+.2, y+.8)]
    for (cx, lo, cz), (rx, hi, rz) in boxes:
        points = np.array([[cx+sx*rx, h, cz+sz*rz] for h in (lo, hi)
                           for sx, sz in ((-1,-1), (1,-1), (1,1), (-1,1))])
        yield points, uv


def mount_tail_camera(project, mid, scale):
    """Relocate the existing blue lens and continue the three strands on the fin."""
    elements = project["elements"]
    fin, camera = elements[9], elements[20]
    if camera["origin"][2] < mid[2]:  # Already exported with the tail mount.
        return
    # Centre of the front glass in OBJ space, also used by WingVariant.lens().
    housing = np.asarray(list(camera["vertices"].values()))
    glass = housing[np.argsort(housing[:, 2])[-8:]]  # Octagonal front rim.
    camera["origin"] = (mid + np.array([0., .20, -1.14]) / scale - glass.mean(0)).tolist()
    loom = dict(elements[17], name="Жгут камеры на киле", uuid="34b33e15-a26f-4e87-9331-77497d488388",
                vertices={}, faces={}, origin=fin["origin"])
    elements.append(loom)

    def parent(children, key):
        for node in children:
            if isinstance(node, dict):
                found = parent(node["children"], key)
                if found is not None:
                    return found
            elif node == key:
                return children

    parent(project["outliner"], camera["uuid"]).remove(camera["uuid"])
    parent(project["outliner"], fin["uuid"]).extend([camera["uuid"], loom["uuid"]])

    # The first rings overlap the original end caps. Keep these short bends in
    # their own mesh so the long boom's collision box does not grow upwards.
    for strand, (start, texel) in enumerate([
            ((.0317, .0510, -1.2707), (2., 3.5)),
            ((.0266, .0516, -1.2265), (5.5, 12.5)),
            ((.0205, .0546, -1.1876), (5.5, 13.5))]):
        x, y, z = start
        dz = .011 * strand
        path = np.array([(x+.002, y, z), (x-.004, y+.006, z+.002),
                         (.015, .079, -1.219+dz*2.4), (.013, .113, -1.203+dz*1.6),
                         (.013, .154, -1.193+dz), (.015, .170, -1.187+dz),
                         (.019, .183, -1.184+dz)])
        for i, point in enumerate(path):
            tangent = path[min(i+1, len(path)-1)] - path[max(i-1, 0)]
            tangent /= np.linalg.norm(tangent)
            u = np.cross(tangent, [1., 0., 0.])
            u /= np.linalg.norm(u)
            v = np.cross(tangent, u)
            ring = []
            for j in range(6):
                angle = j * np.pi / 3
                vertex = point + .0038 * (u*np.cos(angle) + v*np.sin(angle))
                key = f"w{strand}{i}{j}"
                loom["vertices"][key] = (vertex / scale + mid - loom["origin"]).tolist()
                ring.append(key)
            if i:
                for j in range(6):
                    face = [last[j-1], last[j], ring[j], ring[j-1]]
                    uv = (texel + np.array([[-1,-1], [1,-1], [1,1], [-1,1]])*.18).tolist()
                    loom["faces"][f"f{strand}{i}{j}"] = dict(vertices=face, uv=dict(zip(face, uv)), texture=0)
            last = ring


def export(folder, source, kind):
    path, = [f for f in folder.glob("*.bbmodel") if f.stem.removesuffix("[1]") == source]
    project = json.loads(path.read_text(encoding="utf-8-sig"))
    name = kind + ("_white" if "White" in source else "_black" if "Black" in source else "")
    platform = kind.endswith("_launcher")
    pixels, offsets = atlas(project["textures"])
    Image.fromarray(pixels).save(ASSETS / f"textures/block/{name}.png")
    elements = project["elements"]
    assert not any(any(g.get("rotation", [])) for g in project["groups"] + elements)
    points = [np.array(list(e["vertices"].values())) + e["origin"] for e in elements]
    bare = np.concatenate(points[:20] if kind.startswith("geran") else points)
    mid = (bare.min(0) + bare.max(0)) / 2
    if platform:
        # Place the feet on the block face at the original platform size.
        scale = np.array([-1, 1, -1]) * 3.05 / 62.42
        mid[1] = 18 / (16 * scale[1])
    else:
        span, length, mid[1], direction = SIZES[kind]
        width, _, depth = np.ptp(bare, axis=0)
        scale = np.array([direction*span/width, span/width, direction*length/depth])
        assert np.allclose(np.ptp((bare-mid)*scale, axis=0)[[0, 2]], [span, length])
    factor = WORLD_SCALE.get(kind, 1)
    scale *= factor
    if kind == "molniya_1_lite":
        mount_tail_camera(project, mid, scale)
        points = [np.array(list(e["vertices"].values())) + e["origin"] for e in elements]
        output = ROOT / "build/Molniya-1-Lite-Tail.bbmodel"
        output.parent.mkdir(exist_ok=True)
        output.write_text(json.dumps(project, ensure_ascii=False), encoding="utf-8")
    vertices, coords, groups, meshes = [], {}, {}, []
    for index, (e, raw) in enumerate(zip(elements, points)):
        assert e["type"] == "mesh"
        v = (raw - mid)*scale
        if platform and index == 2:
            # Recess the centre of the four crossmembers under the booster.
            # The end brackets stay bolted to the sloping side rails.
            angle = np.radians(17.55)
            up = np.array([0, np.cos(angle), -np.sin(angle)])
            along = np.array([0, np.sin(angle), np.cos(angle)])
            length = (v + [0, 1.125, 0]) @ along
            centre = (abs(v[:, 0]) < .13) & (length > -1.65) & (length < .83)
            v[centre] -= up * .465
        group = "airframe"
        # Keep the exact Blockbench motor as its own mesh. A transverse cut
        # across the tail would also take both trailing edges and the fins.
        if (kind == "geran_4" and index == 15) or (kind == "geran_2" and index in (11, 12, 13, 14)):
            group = "engine"
        elif kind.startswith("geran") and index >= 20:
            group = "booster"
        elif e["name"].startswith("Лопасть") or "Двухлопастной винт" in e["name"]:
            group = "propeller2" if e["origin"][0] < 0 else "propeller"
        if kind == "geran_2" and group == "propeller":
            # Stow the two blades horizontally until the pod clears the rail.
            angle = np.radians(24)
            c, s = np.cos(angle), np.sin(angle)
            v[:, :2] = v[:, :2] @ np.array([[c, s], [-s, c]])
        faces = groups.setdefault(group, [])
        keys = list(e["vertices"])
        ids = {k: i for i, k in enumerate(keys)}
        edges = set()
        for face in e["faces"].values():
            indices = [ids[k] for k in face["vertices"]]
            assert len(indices) in (3, 4)
            edges.update(zip(indices, indices[1:] + indices[:1]))
            uv = np.array([face["uv"][k] for k in face["vertices"]]) + offsets[face["texture"]]
            assert np.all(uv >= 0) and np.all(uv < pixels.shape[1::-1])
            refs = []
            for k, (u, t) in zip(indices, uv):
                key = f"vt {u / pixels.shape[1]:.7f} {1 - t / pixels.shape[0]:.7f}"
                refs.append(f"{len(vertices)+k+1}/{coords.setdefault(key, len(coords)+1)}")
            faces.append("f " + " ".join(refs))
        vertices.extend(v)
        meshes.append((v*16, np.array(sorted(edges)), group))
    if "booster" in groups:
        for pts, uv in saddle(kind, pixels):
            pts *= factor
            refs = []
            for u, t in uv:
                key = f"vt {u / pixels.shape[1]:.7f} {1 - t / pixels.shape[0]:.7f}"
                refs.append(coords.setdefault(key, len(coords)+1))
            for indices in [(0,1,2,3), (7,6,5,4), (0,4,5,1), (1,5,6,2), (2,6,7,3), (3,7,4,0)]:
                corners = [f"{len(vertices)+k+1}/{ref}" for k, ref in zip(indices, refs)]
                groups.setdefault("saddle", []).append("f " + " ".join(corners))
            vertices.extend(pts / 16)
            meshes.append((pts, None, "saddle"))
    texture = f"kvn:block/{name}"
    base = ASSETS / "models/hornet" / name
    base.with_suffix(".mtl").write_text(f"newmtl shell\nKa 0 0 0\nKd 1 1 1\nmap_Kd {texture}\n", encoding="ascii")
    lines = [f"mtllib {name}.mtl"] + ["v " + " ".join(f"{x+.5:.7f}" for x in v) for v in vertices] + list(coords)
    for group, faces in groups.items():
        lines.extend([f"o {group}", "usemtl shell", *faces])
    base.with_suffix(".obj").write_text("\n".join(lines)+"\n", encoding="ascii")
    template = "hornet_launcher" if platform else "hornet"
    item = json.loads((ASSETS / f"models/item/{template}.json").read_text())
    item["textures"] = item["base"]["textures"] = {"particle": texture}
    item["perspectives"]["gui"]["textures"]["layer0"] = "kvn:item/" + name
    model = item["base"]
    model["model"] = f"kvn:models/hornet/{name}.obj"
    if not platform:
        for transform in model["display"].values():
            transform["scale"] = [round(n/factor, 7) for n in transform.get("scale", [1,1,1])]
    if "saddle" in groups:
        model["visibility"] = {"saddle": False}
    (ASSETS / f"models/item/{name}.json").write_text(json.dumps(item, indent=2)+"\n")
    del model["display"]
    parts = {group: {group} for group in groups}
    if "booster" in groups:
        parts["mounted"] = {"airframe", "booster", "saddle", "engine"}
        parts["shell"] = {"airframe"}
        parts["airframe"].add("engine")
    for group, visible in parts.items():
        model["visibility"] = {g: False for g in groups if g not in visible}
        (base.parent / f"{name}_{group}.json").write_text(json.dumps(model, indent=2)+"\n")
    print(name, len(vertices), sorted(groups))
    return meshes


# First vertex of every named element in the exported OBJ files. Hitboxes can be
# rebuilt from these files alone, without the supplied Blockbench projects.
STARTS = {
    "geran_2": [0, 154, 170, 202, 269, 285, 349, 375, 442, 458, 522, 548, 628, 688, 748, 780, 800, 820, 880,
        912, 1152],
    "geran_4": [0, 108, 138, 168, 256, 344, 352, 360, 368, 386, 418, 426, 434, 442, 460, 492, 588, 624, 684,
        716, 956],
    "darts": [0, 58, 86, 128, 214, 310, 326, 421, 480, 532, 628, 695, 754, 783, 812, 828, 940, 1183, 1236,
        1264],
    "darts_twin": [0, 210, 238, 280, 337, 433, 595, 613, 647, 714, 773, 840, 899, 928, 957, 973, 981, 1093,
        1352, 1405, 1433, 1461, 1720, 1773, 1801],
    "molniya_1_lite": [0, 40, 48, 82, 122, 130, 164, 292, 392, 450, 492, 544, 592, 664, 672, 728, 784, 908, 1058,
        1098, 1138, 1174],
}


def exported(kind):
    """Recover the elements with their edges from an OBJ, as returned by export()."""
    name = kind + ("_white" if kind in ("darts", "darts_twin", "geran_2") else "")
    vertices, faces, group = [], [], None
    for line in (ASSETS / f"models/hornet/{name}.obj").read_text(encoding="ascii").splitlines():
        key, *fields = line.split()
        if key == "v":
            vertices.append([(float(x) - .5) * 16 for x in fields])
        elif key == "o":
            group = fields[0]
        elif key == "f":
            faces.append((group, [int(f.split("/")[0]) - 1 for f in fields]))
    vertices = np.array(vertices)
    starts = STARTS[kind]
    meshes = []
    for lo, hi in zip(starts, starts[1:] + [len(vertices)]):
        edges, groups = set(), set()
        for group, f in faces:
            if lo <= f[0] < hi:
                f = [i - lo for i in f]
                assert min(f) >= 0 and max(f) < hi - lo
                edges.update(zip(f, f[1:] + f[:1]))
                groups.add(group)
        # The last range holds the whole booster with its saddle. They have a box each.
        for group in sorted(groups):
            used = sorted({i - lo for g, f in faces if g == group for i in f if lo <= i < hi})
            renumber = {i: n for n, i in enumerate(used)}
            meshes.append((vertices[lo:hi][used], np.array(sorted(
                (renumber[i], renumber[j]) for i, j in edges if i in renumber)), group))
    return meshes


def section(verts, edges, axis, lo, hi):
    """Vertices between two planes, plus the edges' intersections with both."""
    ends = verts[edges]
    ends = ends[ends[:, 0, axis] < ends[:, 1, axis]]
    a, b = ends[:, 0], ends[:, 1]
    points = [verts[(verts[:, axis] >= lo - 1e-9) & (verts[:, axis] <= hi + 1e-9)]]
    for cut in (lo, hi):
        mask = (a[:, axis] < cut) & (b[:, axis] > cut)
        p, d = a[mask], b[mask]-a[mask]
        points.append(p + d*((cut-p[:, axis])/d[:, axis])[:, None])
    return np.concatenate(points)


def edge(t, w, lo, hi):
    """Values at lo and hi of the straight line above all points (t, w) that is lowest midway."""
    hull = []
    for p in sorted(zip(t, w)):
        while len(hull) > 1 and ((hull[-1][0]-hull[-2][0])*(p[1]-hull[-2][1])
                                 >= (hull[-1][1]-hull[-2][1])*(p[0]-hull[-2][0])):
            hull.pop()
        hull.append(p)
    if len(hull) > 1 and hull[0][0] == hull[1][0]:
        del hull[0]
    if len(hull) == 1:
        return np.array([hull[0][1]] * 2)
    i = min(max(np.searchsorted([p[0] for p in hull], (lo+hi)/2), 1), len(hull)-1)
    (t0, w0), (t1, w1) = hull[i-1:i+1]
    return w0 + (w1-w0)/(t1-t0)*(np.array([lo, hi])-t0)


def taper(points, axis, lo=None, hi=None):
    """Tightest wedge along an axis: a rectangle at each end joined by flat faces.

    Returns the axis and both ends as [low, high] per remaining axis."""
    lo = points[:, axis].min() if lo is None else lo
    hi = points[:, axis].max() if hi is None else hi
    ends = np.zeros((2, 2, 2))
    for k, other in enumerate(i for i in range(3) if i != axis):
        ends[:, k, 0] = -edge(points[:, axis], -points[:, other], lo, hi)
        ends[:, k, 1] = edge(points[:, axis], points[:, other], lo, hi)
    middle, size = ends.mean(2), ends[:, :, 1]-ends[:, :, 0]
    thin = size < .09
    ends[:, :, 0][thin] = middle[thin] - .045
    ends[:, :, 1][thin] = middle[thin] + .045
    return axis, lo, hi, ends


def hull(kind, meshes):
    # Indices follow the named elements of the supplied projects, shared across liveries.
    parts, props, mount = [], {}, {"booster": [], "saddle": []}
    if kind == "darts":
        arms, motors, lenses = [6,7,10,11,12,13], [16,17], [8,9]
    elif kind == "darts_twin":
        arms, motors, lenses = [8,9,10,11,12,13], [17,18,21,22], [3,4]
    elif kind == "molniya_1_lite":
        arms, motors, lenses = [0,1,2,3,4,5,8], [10], [20]
    elif kind == "geran_2":
        arms, motors, lenses = [3,4,5,7,8,9], [11,12,13,14], [17,18,19]
    else:
        arms, motors, lenses = [3,4,5,6,7,9,10,11,12,14], [15], [17,18,19]
    panels = {"molniya_1_lite": (1, 4), "geran_2": (4, 8), "geran_4": (5, 6, 10, 11)}
    # Small neighbours that share one box.
    joined = {"darts": [(8,9), (16,17)], "darts_twin": [(3,4), (6,7), (17,18), (21,22)],
              "molniya_1_lite": [(13,14,15,18,19)], "geran_2": [(12,13), (17,18,19)],
              "geran_4": [(17,18,19)]}[kind]
    # Axis of the taper, then the places where the outline of the model bends.
    # Everything else keeps its plain box.
    bends = {**dict.fromkeys(("darts", "darts_twin"), {0: (2, 10), 2: (2,), 12: (0,), 13: (0,), 14: (1,)}),
             "molniya_1_lite": {9: (1, 1)},
             "geran_2": {0: (2, 11.65, 34), 1: (1,), 3: (0,), 4: (0,), 6: (1, 0), 7: (0,), 8: (0,), 10: (1, 0)},
             "geran_4": {0: (2, 13.97, 32), 2: (2,), 3: (0, 16.78), 4: (0, -16.78), 8: (1, 0), 9: (0,),
                         13: (1, 0), 14: (0,), **{i: (2,) for i in (5, 6, 7, 10, 11, 12)}}}[kind]
    for i, (v, edges, group) in enumerate(meshes):
        if group in mount:
            mount[group].extend(v)
            continue
        if group.startswith("propeller"):
            props.setdefault(group, []).extend(v)
            continue
        tag = "Arm" if i in arms else "Motor" if i in motors else "Camera" if i in lenses else "Body"
        if i in panels.get(kind, ()):
            tag = "Aileron"
        group = next((g for g in joined if i in g), (i,))
        if i != group[0]:
            continue
        index = arms.index(i) if i in arms else 0
        if kind.startswith("darts") and i in (arms[0], arms[2]):
            # The upper skin has a seam, the underside spans the hinge. Match
            # the split in HornetSkin and leave the root and tip stationary.
            seam = (.46249 if kind == "darts" else .43198) * 16
            lo, hi = v.min(0), v.max(0)
            sign = np.sign(lo[0])
            root, tip = sign * .712 * 16, sign * 1.894 * 16
            inner, outer = sorted((lo[0], hi[0]), key=abs)
            def box(x1, x2, y1, y2, z1, z2):
                return np.array([[x1, y1, z1], [x2, y2, z2]])
            parts.append(("Arm", index, box(inner, outer, lo[1], hi[1], seam, hi[2])))
            for a, b in [(inner, root), (tip, outer)]:
                parts.append(("Arm", index, box(a, b, lo[1], hi[1], lo[2], seam)))
            parts.append(("Aileron", index, box(root, tip, .112*16, .15*16, lo[2], seam)))
            continue
        if i in bends:
            axis, *cuts = bends[i]
            points, lines = v, edges
            if kind == "geran_2" and i in (3, 7):
                # The probe on the leading edge has its own box. The fairing at the
                # root ends inside the fuselage and the elevon.
                probe = abs(abs(v[:, 0]) - 21.77) < .2
                parts.append((tag, index, v[probe]))
                keep = ~probe & (v[:, 2] > -30.2) & (v[:, 1] < 1.92)
                points, lines = v[keep], (np.cumsum(keep)-1)[edges[keep[edges].all(1)]]
            limits = [v[:, axis].min(), *cuts, v[:, axis].max()]
            if kind == "geran_4" and i in (3, 4):
                # The edge sweeps back more sharply inside the fuselage. Start at its side.
                limits[0 if i == 3 else -1] = 3.4 if i == 3 else -3.4
            for segment, (lo, hi) in enumerate(zip(limits, limits[1:])):
                # Give the existing nose segments the gameplay payload tag, without
                # adding a second overlapping collider or changing the silhouette.
                payload = kind.startswith("geran") and i == 0 and segment > 0
                parts.append(("Pod" if payload else tag, index,
                              taper(section(points, lines, axis, lo, hi), axis, lo, hi)))
            continue
        parts.append((tag, index, np.concatenate([meshes[j][0] for j in group])))
    for i, vertices in enumerate(props.values()):
        parts.append(("Blade", i, np.asarray(vertices)))
    table = rust_parts(kind, parts)
    if mount["booster"]:
        assert len(parts) + len(mount) <= 45
        table += rust_parts(kind + "_mount", [("Rack", i, np.asarray(v)) for i, v in enumerate(mount.values())])
    return table


def rust_parts(kind, parts):
    assert len(parts) <= 45
    rows = []
    vec = lambda p: "[" + ", ".join(f"{x:.4f}" for x in p) + "]"
    for tag, index, v in parts:
        shape = "None"
        if isinstance(v, tuple):
            axis, lo, hi, ends = v
            across = [i for i in range(3) if i != axis]
            box = np.zeros((2, 3))
            box[:, axis] = lo, hi
            box[:, across] = ends[:, :, 0].min(0), ends[:, :, 1].max(0)
            ends = ends - box.mean(0)[across][None, :, None]
            shape = f"Some(({axis}, [{vec(ends[0].ravel())}, {vec(ends[1].ravel())}]))"
            v = box
        center = (v.min(0) + v.max(0)) / 2
        size = np.maximum(.09, np.ptp(v, axis=0))
        rows.append(f"    ({tag}, {index}, {vec(center)}, {vec(size)}, {shape}),")
    return f"const {kind.upper()}_PARTS: &[WingPart] = &[\n" + "\n".join(rows) + "\n];\n"


if __name__ == "__main__":
    tables = {}
    if len(sys.argv) < 2:
        tables = {kind: hull(kind, exported(kind)) for kind in STARTS}
        SOURCES.clear()
    for source, kind in SOURCES.items():
        colors = ["-White", "-Black"] if kind in ("darts", "darts_twin", "geran_2") else [""]
        for suffix in colors:
            model = source + suffix + ("-V6" if kind == "geran_2" else "")
            meshes = export(Path(sys.argv[1]), model, kind)
            if not kind.endswith("_launcher"):
                table = hull(kind, meshes)
                assert tables.setdefault(kind, table) == table, model
    (ROOT / "native/src/wing_parts.rs").write_text(
        "// Generated by blockbench/aircraft.py in local model pixels.\n"
        "type WingPart = (Part, usize, V, V, Option<Taper>);\n\n" + "\n".join(tables.values()))
