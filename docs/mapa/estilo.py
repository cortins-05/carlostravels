#!/usr/bin/env python3
"""The map style, "El mapa plegado": one set of layers, one palette per theme.

    python3 docs/mapa/estilo.py

writes assets/mapa/claro.json and noche.json, which both apps ship. Edit this file, never those.
Only old, plain expressions: whatever is added must exist in MapLibre Native, not just GL JS.
"""

import json
from pathlib import Path

OUT = Path(__file__).resolve().parent / "assets/mapa"

# Where the geography comes from. The layers below only assume the OpenMapTiles schema, so
# another provider of it needs no other change.
SOURCES = {"openmaptiles": {"type": "vector", "url": "https://tiles.openfreemap.org/planet"}}
GLYPHS = "asset://mapa/glifos/{fontstack}/{range}.pbf"

PALETTES = {
    "claro": {
        "land": "#DCEBDD", "urban": "#D5E6D8", "wood": "#C2DDC0", "grass": "#CDE4C6",
        "park": "#BFDEB8", "sand": "#EFEBCD", "ice": "#F4F9F7",
        "water": "#A3D0E3", "shore": "#C9E5EF", "building": "#C9DBCF",
        "road": "#FFFFFF", "road_minor": "#FFFFFF", "casing": "#B7CDC1", "rail": "#7F9C91",
        "ferry": "#4E8CA8", "border": "#6F8D82", "region": "#98B2A7",
        "ink": "#16302B", "soft": "#3A554E", "halo": "#EAF2EE",
        "water_ink": "#12506B", "water_halo": "#CDE5F0",
    },
    "noche": {
        "land": "#11241F", "urban": "#152A25", "wood": "#17342A", "grass": "#153027",
        "park": "#1A3B2D", "sand": "#2B3326", "ice": "#33504A",
        "water": "#0F2E47", "shore": "#1A4361", "building": "#213B34",
        "road": "#6E8C83", "road_minor": "#47645B", "casing": "#0A1815", "rail": "#6F8F86",
        "ferry": "#3E7391", "border": "#86A69C", "region": "#4D6B62",
        "ink": "#EAF2EE", "soft": "#B9CFC8", "halo": "#0F1F1C",
        "water_ink": "#A9D4E6", "water_halo": "#0F2E47",
    },
}

MAJOR_RANK = 5  # OpenMapTiles: 1 is the most important city

CITY_FONT = ["Bricolage-ExtraBold"]
TEXT_FONT = ["NunitoSans-Bold"]
HAND_FONT = ["Caveat-SemiBold"]

# Spanish where OpenStreetMap has it, then a name in Latin letters, then the local one.
NAME = ["coalesce", ["get", "name:es"], ["get", "name:latin"], ["get", "name"]]


def classes(*names):
    return ["match", ["get", "class"], list(names), True, False]


def zoomed(*stops, base=1.0):
    curve = ["linear"] if base == 1.0 else ["exponential", base]
    return ["interpolate", curve, ["zoom"], *stops]


def layers(c):
    def layer(name, kind, source_layer, paint, layout=None, where=None, low=None, high=None):
        result = {"id": name, "type": kind, "source": "openmaptiles", "source-layer": source_layer}
        if low is not None:
            result["minzoom"] = low
        if high is not None:
            result["maxzoom"] = high
        if where is not None:
            result["filter"] = where
        if layout:
            result["layout"] = layout
        result["paint"] = paint
        return result

    def area(name, source_layer, colour, where=None, **extra):
        return layer(name, "fill", source_layer, {"fill-color": colour, **extra.pop("paint", {})},
                     where=where, **extra)

    def soft_edge(name, source_layer, colour, where, low):
        # A round-joined line of the fill's own colour takes the corners off woods and parks.
        return layer(name, "line", source_layer,
                     {"line-color": colour, "line-width": zoomed(8, 1.5, 14, 5), "line-blur": 0.5},
                     {"line-join": "round", "line-cap": "round"}, where=where, low=low)

    def line(name, source_layer, colour, width, where=None, dash=None, paint=None, **extra):
        values = {"line-color": colour, "line-width": width, **(paint or {})}
        layout = {"line-join": "round"}
        if dash:
            values["line-dasharray"] = dash
        else:
            layout["line-cap"] = "round"
        return layer(name, "line", source_layer, values, layout, where=where, **extra)

    def label(name, source_layer, font, size, colour=None, halo=None, where=None, field=NAME,
              layout=None, **extra):
        return layer(
            name, "symbol", source_layer,
            {"text-color": colour or c["ink"], "text-halo-color": halo or c["halo"],
             "text-halo-width": 1.6, "text-halo-blur": 0.4},
            {"text-field": field, "text-font": font, "text-size": size, "text-max-width": 8,
             **(layout or {})},
            where=where, **extra)

    arteries = classes("motorway", "trunk", "primary")
    local_roads = classes("secondary", "tertiary")

    def main_width(extra):
        def at(motorway, primary, secondary):
            return ["match", ["get", "class"], "motorway", motorway + extra,
                    ["trunk", "primary"], primary + extra, secondary + extra]

        return zoomed(5, at(0.7, 0.5, 0.3), 9, at(1.6, 0.9, 0.6), 12, at(3.6, 3.0, 2.0),
                      14, at(6.5, 5.5, 4.2), 18, at(24, 22, 18), base=1.4)

    def minor_width(extra):
        return zoomed(12, 0.6 + extra, 14, 2.4 + extra, 16, 7 + extra, 18, 15 + extra, base=1.4)

    aside = {"text-variable-anchor": ["center", "top", "bottom", "left", "right"],
             "text-radial-offset": 2.3, "text-justify": "auto"}
    tunnel_faded = {"line-opacity": ["match", ["get", "brunnel"], "tunnel", 0.45, 1]}
    streets = classes("minor", "service", "track")
    peak = ["case", ["has", "ele"],
            ["concat", NAME, "\n", ["to-string", ["get", "ele"]], " m"], NAME]

    return [
        {"id": "background", "type": "background", "paint": {"background-color": c["land"]}},
        area("urban", "landuse", c["urban"], classes("residential"), low=8, high=15),
        area("wood", "landcover", c["wood"], classes("wood"),
             paint={"fill-opacity": zoomed(7, 0.45, 12, 0.85)}),
        soft_edge("wood-edge", "landcover", c["wood"], classes("wood"), 12),
        area("grass", "landcover", c["grass"], classes("grass", "wetland"),
             paint={"fill-opacity": 0.8}),
        area("sand", "landcover", c["sand"], classes("sand")),
        area("ice", "landcover", c["ice"], classes("ice")),
        area("park", "park", c["park"], paint={"fill-opacity": 0.6}, low=6),
        area("green", "landuse", c["park"], classes("cemetery", "pitch", "stadium"), low=12),
        soft_edge("park-edge", "park", c["park"], None, 12),
        area("water", "water", c["water"], ["!=", ["get", "brunnel"], "tunnel"]),
        # A pale band along the coast, as printed maps have it.
        line("shore", "water", c["shore"], zoomed(3, 0.8, 8, 2, 14, 4),
             where=["!=", ["get", "brunnel"], "tunnel"], paint={"line-blur": 1}, low=3),
        line("river", "waterway", c["water"], zoomed(8, 0.8, 14, 3.5, 18, 10, base=1.3),
             where=["!=", ["get", "brunnel"], "tunnel"], low=8),
        area("building", "building", c["building"], low=15,
             paint={"fill-opacity": zoomed(15, 0, 16.5, 0.6)}),
        line("ferry", "transportation", c["ferry"], 1.2, classes("ferry"), dash=[3, 4], low=7,
             paint={"line-opacity": 0.7}),
        line("border-region", "boundary", c["region"], 0.8, dash=[2, 2], low=5,
             where=["all", ["==", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1]]),
        line("border", "boundary", c["border"], zoomed(1, 0.6, 6, 1.4, 12, 2.2), dash=[4, 2],
             where=["all", ["==", ["get", "admin_level"], 2], ["!=", ["get", "maritime"], 1]]),
        line("casing-minor", "transportation", c["casing"], minor_width(1.6), streets,
             paint=tunnel_faded, low=13.5),
        line("casing-local", "transportation", c["casing"], main_width(1.6), local_roads,
             paint=tunnel_faded, low=12.5),
        line("casing-main", "transportation", c["casing"], main_width(1.6), arteries,
             paint=tunnel_faded, low=11),
        line("path", "transportation", c["road_minor"], zoomed(14, 1, 18, 3),
             classes("path"), dash=[2, 1.5], low=14),
        line("road-minor", "transportation", c["road_minor"], minor_width(0), streets,
             paint=tunnel_faded, low=12),
        line("road-local", "transportation", c["road"], main_width(0), local_roads,
             paint=tunnel_faded, low=10.5),
        line("road-main", "transportation", c["road"], main_width(0), arteries,
             paint=tunnel_faded, low=5),
        line("rail", "transportation", c["rail"], zoomed(10, 0.8, 16, 2),
             ["all", classes("rail", "transit"), ["!=", ["get", "brunnel"], "tunnel"]],
             dash=[4, 3], low=10),

        label("street-name", "transportation_name", TEXT_FONT, zoomed(14, 11, 18, 15), c["soft"],
              layout={"symbol-placement": "line", "symbol-spacing": 320}, low=14),
        label("peak-name", "mountain_peak", TEXT_FONT, 11, c["soft"], field=peak,
              where=["has", "name"], low=10),
        label("river-name", "waterway", HAND_FONT, zoomed(11, 15, 16, 20), c["water_ink"],
              c["water_halo"], layout={"symbol-placement": "line", "symbol-spacing": 350}, low=11),
        label("water-line-name", "water_name", HAND_FONT, zoomed(3, 15, 14, 21), c["water_ink"],
              c["water_halo"], where=["==", ["geometry-type"], "LineString"],
              layout={"symbol-placement": "line", "symbol-spacing": 400}),
        label("water-name", "water_name", HAND_FONT,
              zoomed(1, ["match", ["get", "class"], "ocean", 17, 14],
                     8, ["match", ["get", "class"], "ocean", 24, 18],
                     14, ["match", ["get", "class"], "ocean", 26, 21]),
              c["water_ink"], c["water_halo"],
              where=["all", ["!=", ["geometry-type"], "LineString"], ["!=", ["get", "class"], "lake"]],
              layout={"text-letter-spacing": 0.04}),
        # Lakes only from afar: close up, the same class names every pond and fountain.
        label("lake-name", "water_name", HAND_FONT, zoomed(6, 15, 13, 19), c["water_ink"],
              c["water_halo"],
              where=["all", ["!=", ["geometry-type"], "LineString"], classes("lake")], high=13),
        label("island-name", "place", HAND_FONT, zoomed(6, 14, 14, 21), c["soft"],
              where=classes("island"), low=6),
        label("village-name", "place", TEXT_FONT, zoomed(10, 11, 16, 15), c["soft"],
              where=classes("village", "hamlet"), low=10, high=17),
        label("quarter-name", "place", TEXT_FONT, zoomed(12, 10.5, 16, 14), c["soft"],
              where=classes("suburb", "quarter", "neighbourhood"),
              layout={"text-letter-spacing": 0.08, "text-transform": "uppercase"}, low=12, high=17),
        label("town-name", "place", CITY_FONT, zoomed(8, 12, 14, 18), where=classes("town"),
              layout={"symbol-sort-key": ["get", "rank"], "text-padding": 10, **aside},
              low=9.5, high=16),
        # Municipalities around a big city are quieter than the city itself.
        label("city-name", "place", CITY_FONT, zoomed(5, 11, 9, 13, 14, 18),
              where=["all", classes("city"), [">", ["get", "rank"], MAJOR_RANK]],
              layout={"symbol-sort-key": ["get", "rank"], "text-padding": 14, **aside},
              low=5, high=15),
        label("major-city-name", "place", CITY_FONT,
              zoomed(3, 12.5, 8, ["step", ["get", "rank"], 21, 4, 17], 13,
                     ["step", ["get", "rank"], 27, 4, 23]),
              where=["all", classes("city"), ["<=", ["get", "rank"], MAJOR_RANK]],
              layout={"symbol-sort-key": ["get", "rank"], "text-transform": "uppercase", **aside},
              low=2, high=15),
        label("state-name", "place", TEXT_FONT, 11, c["soft"], where=classes("state", "province"),
              layout={"text-letter-spacing": 0.1, "text-transform": "uppercase"}, low=5, high=8),
        label("country-name", "place", TEXT_FONT,
              zoomed(1, ["step", ["get", "rank"], 11.5, 3, 10],
                     6, ["step", ["get", "rank"], 18, 3, 15]),
              where=classes("country"),
              layout={"symbol-sort-key": ["get", "rank"], "text-letter-spacing": 0.14,
                      "text-transform": "uppercase"}, high=8),
    ]


def style(theme):
    return {
        "version": 8,
        "name": f"Cuaderno ({theme})",
        "sources": SOURCES,
        "glyphs": GLYPHS,
        # No fading of names when a theme is swapped or tiles arrive.
        "transition": {"duration": 0, "delay": 0},
        "layers": layers(PALETTES[theme]),
    }


def render(theme):
    return json.dumps(style(theme), ensure_ascii=False, indent=1) + "\n"


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for theme in PALETTES:
        (OUT / f"{theme}.json").write_text(render(theme), encoding="utf-8")
