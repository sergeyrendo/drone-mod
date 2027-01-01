"""Export the supplied Blockbench meshes and local collision boxes. Item sprites are maintained separately.
Usage: python blockbench/aircraft.py <folder with .bbmodel files>  (NumPy, Pillow)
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


def slices(verts, edges, axis, count):
    """Intersect the edges with each section plane so swept wings stay tapered."""
    ends = verts[edges]
    ends = ends[ends[:, 0, axis] < ends[:, 1, axis]]
    a, b = ends[:, 0], ends[:, 1]
    cuts = np.linspace(verts[:, axis].min(), verts[:, axis].max(), count+1)
    for lo, hi in zip(cuts, cuts[1:]):
        inside = verts[(verts[:, axis] >= lo) & (verts[:, axis] <= hi)]
        points = [inside]
        for cut in (lo, hi):
            mask = (a[:, axis] < cut) & (b[:, axis] > cut)
            p, d = a[mask], b[mask]-a[mask]
            points.append(p + d*((cut-p[:, axis])/d[:, axis])[:, None])
        section = np.concatenate(points)
        if len(section):
            yield section


def hull(kind, meshes):
    # Indices follow the named elements of the supplied projects, shared across liveries.
    parts, props, mount = [], {}, {"booster": [], "saddle": []}
    if kind == "darts":
        arms, motors, lenses, fins = [6,7,10,11,12,13], [16,17], [8,9], [14]
    elif kind == "darts_twin":
        arms, motors, lenses, fins = [8,9,10,11,12,13], [17,18,21,22], [3,4], [14]
    elif kind == "molniya_1_lite":
        arms, motors, lenses, fins = [0,1,2,3,4,5,8], [10], [20], [9]
    elif kind == "geran_2":
        arms, motors, lenses, fins = [3,4,5,7,8,9], [11,12,13,14], [17,18,19], [6,10]
    else:
        arms, motors, lenses, fins = [3,4,5,6,7,9,10,11,12,14], [15], [17,18,19], [8,13]
    panels = {"molniya_1_lite": (1, 4), "geran_2": (4, 8), "geran_4": (5, 6, 10, 11)}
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
            index = arms.index(i)
            parts.append(("Arm", index, box(inner, outer, lo[1], hi[1], seam, hi[2])))
            for a, b in [(inner, root), (tip, outer)]:
                parts.append(("Arm", index, box(a, b, lo[1], hi[1], lo[2], seam)))
            parts.append(("Aileron", index, box(root, tip, .112*16, .15*16, lo[2], seam)))
            continue
        axis, count = 2, 1
        if kind.startswith("geran"):
            if i in (3, 7 if kind == "geran_2" else 4):
                axis, count = 0, 10
            elif i == 0:
                count = 5
        elif i in fins:
            axis, count = 1, 3
        elif kind.startswith("darts") and i in (0, 2):
            count = 4
        for segment, section in enumerate(slices(v, edges, axis, count)):
            # Give one existing hull segment the gameplay payload tag, without
            # adding a second overlapping collider or changing the silhouette.
            payload = kind.startswith("geran") and i == 0 and segment == 2
            parts.append(("Pod" if payload else tag, arms.index(i) if i in arms else 0, section))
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
    for tag, index, v in parts:
        center = (v.min(0) + v.max(0)) / 2
        size = np.maximum(.09, np.ptp(v, axis=0))
        vec = lambda p: "[" + ", ".join(f"{x:.4f}" for x in p) + "]"
        rows.append(f"    ({tag}, {index}, {vec(center)}, {vec(size)}),")
    return f"const {kind.upper()}_PARTS: &[WingPart] = &[\n" + "\n".join(rows) + "\n];\n"


if __name__ == "__main__":
    tables = {}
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
        "type WingPart = (Part, usize, V, V);\n\n" + "\n".join(tables.values()))
