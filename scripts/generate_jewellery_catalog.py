"""Generate an opt-in PostgreSQL catalog seed and matching original SVG illustrations."""
from pathlib import Path
import math
import xml.etree.ElementTree as ET

BACKEND = Path(__file__).resolve().parents[1]
FRONTEND = BACKEND.parent / "frontend"
IMAGES = FRONTEND / "public" / "images" / "catalog"
SQL = BACKEND / "docs" / "sql" / "jewellery-catalog.sql"

DESIGNS = ["Lotus", "Aura", "Meher", "Petal", "Crown", "Saanvi",
           "Ember", "Veda", "Pearl", "Iris", "Dawn", "Mira"]
CATEGORIES = {
    "Ring": 3.0, "Earrings": 4.0, "Necklace": 18.0, "Bangle": 12.0,
    "Bracelet": 8.0, "Chain": 10.0, "Pendant": 3.5, "Anklet": 9.0,
    "Nose Pin": 1.0, "Brooch": 5.0,
}
COLORS = {
    18: ("#92551f", "#e0a252", "#fff0b5"),
    22: ("#985914", "#e8b63e", "#fff3b0"),
    24: ("#a16a0b", "#f3c83d", "#fff6bf"),
}


def gem(x, y, radius, petals):
    pieces = []
    for i in range(petals):
        a = 2 * math.pi * i / petals
        cx, cy = x + radius * .72 * math.cos(a), y + radius * .72 * math.sin(a)
        pieces.append(f'<ellipse cx="{cx:.2f}" cy="{cy:.2f}" rx="{radius*.30:.2f}" ry="{radius*.43:.2f}" transform="rotate({math.degrees(a)+90:.2f} {cx:.2f} {cy:.2f})" fill="url(#gold)" stroke="#82551e" stroke-width="1"/>')
    pieces.append(f'<circle cx="{x}" cy="{y}" r="{radius*.48:.2f}" fill="url(#stone)" stroke="#9b681e" stroke-width="2"/>')
    pieces.append(f'<circle cx="{x-radius*.15:.2f}" cy="{y-radius*.18:.2f}" r="{radius*.12:.2f}" fill="#fff" opacity=".85"/>')
    return "".join(pieces)


def band(path, width=8):
    return (f'<path d="{path}" fill="none" stroke="#80501c" stroke-width="{width+3}" stroke-linecap="round"/>'
            f'<path d="{path}" fill="none" stroke="url(#gold)" stroke-width="{width}" stroke-linecap="round"/>')


def illustration(category, design, purity):
    dark, mid, light = COLORS[purity]
    petals = 5 + design % 5
    r = 18 + design % 4 * 2
    if category == "Ring":
        art = '<ellipse cx="160" cy="153" rx="62" ry="43" fill="none" stroke="#80501c" stroke-width="15"/><ellipse cx="160" cy="150" rx="62" ry="43" fill="none" stroke="url(#gold)" stroke-width="11"/>' + gem(160, 103, r+5, petals)
    elif category == "Earrings":
        art = "".join(band(f'M{x-7} 78 Q{x-18} 46 {x+5} 53 Q{x+21} 60 {x} 88 L{x} 105', 4) + gem(x, 132, r+4, petals) + band(f'M{x} 155 L{x} 168', 3) + gem(x, 179, 10+design%4, petals) for x in (107, 213))
    elif category in ("Necklace", "Chain", "Anklet"):
        top = 45 if category == "Necklace" else 62
        bottom = 158 if category == "Necklace" else 172
        art = band(f'M63 {top} Q65 {bottom} 160 {bottom} Q255 {bottom} 257 {top}', 5 if category == "Chain" else 7)
        for i in range(1, 22):
            t = i / 22
            x = 63 + 194*t
            y = top + (bottom-top)*4*t*(1-t)
            art += f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{2+design%3*.5:.1f}" fill="url(#gold)" stroke="#88551c" stroke-width=".7"/>'
        if category == "Necklace":
            art += gem(160, bottom+20, r+3, petals)
    elif category in ("Bangle", "Bracelet"):
        art = '<ellipse cx="160" cy="132" rx="88" ry="49" fill="none" stroke="#80501c" stroke-width="16"/><ellipse cx="160" cy="128" rx="88" ry="49" fill="none" stroke="url(#gold)" stroke-width="12"/>'
        for i in range(10):
            a = math.pi * (i+1)/11
            art += gem(round(160+82*math.cos(a), 1), round(128+48*math.sin(a), 1), 6+design%3, petals)
    elif category == "Pendant":
        art = band('M115 48 Q120 73 160 91 Q200 73 205 48', 4) + band('M160 91 L160 108', 4) + gem(160, 140, r+14, petals)
    elif category == "Nose Pin":
        art = gem(160, 130, r+8, petals) + band('M160 149 Q170 167 183 157', 3)
    else:
        art = gem(160, 126, r+20, petals) + band('M132 173 L188 173', 3)
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 240" role="img">
<defs>
<linearGradient id="gold" x1="0" y1="0" x2=".85" y2="1"><stop stop-color="{dark}"/><stop offset=".24" stop-color="{light}"/><stop offset=".48" stop-color="{mid}"/><stop offset=".68" stop-color="{light}"/><stop offset="1" stop-color="{dark}"/></linearGradient>
<radialGradient id="stone"><stop stop-color="#fff"/><stop offset=".5" stop-color="#f6e7cb"/><stop offset="1" stop-color="#aa865b"/></radialGradient>
<radialGradient id="bg"><stop stop-color="#fffdf8"/><stop offset="1" stop-color="#e9ded0"/></radialGradient>
<filter id="shadow" x="-30%" y="-30%" width="160%" height="170%"><feDropShadow dx="1" dy="5" stdDeviation="4" flood-color="#604329" flood-opacity=".25"/></filter>
</defs><rect width="320" height="240" fill="url(#bg)"/><ellipse cx="160" cy="205" rx="82" ry="9" fill="#795d41" opacity=".12"/><g filter="url(#shadow)">{art}</g></svg>'''


def quote(value):
    return "'" + str(value).replace("'", "''") + "'"


def main():
    IMAGES.mkdir(parents=True, exist_ok=True)
    rows = []
    for category, base in CATEGORIES.items():
        slug = category.lower().replace(" ", "-")
        for index, design in enumerate(DESIGNS):
            for purity in (18, 22, 24):
                filename = f"{slug}-{index+1:02d}-{purity}k.svg"
                svg = illustration(category, index, purity)
                ET.fromstring(svg)
                (IMAGES / filename).write_text(svg, encoding="utf-8")
                for size in range(6):
                    name = f"Luxora {design} {category} {purity}K S{size+1}"
                    weight = round(base * (0.75 + size * 0.12 + index * 0.015), 2)
                    stock = 5 + (index * 7 + size * 3 + purity) % 36
                    making = round(10 + index % 5 * 1.5 + size * .5, 1)
                    rows.append((name, category, f"/images/catalog/{filename}", stock, purity, weight, making))
    assert len(rows) == 2160 and len({r[0] for r in rows}) == len(rows)
    values = ",\n".join("(" + ", ".join(quote(v) if isinstance(v, str) else str(v) for v in row) + ")" for row in rows)
    sql = """-- Optional fictional catalog. Review before importing into any database.
-- Re-running skips existing names and leaves existing products unchanged.
BEGIN;
LOCK TABLE product IN SHARE ROW EXCLUSIVE MODE;
WITH v(name, category, image_url, stock, purity, weight, making) AS (VALUES
""" + values + """
)
INSERT INTO product (name, category, image_url, stock, purity, weight_in_grams, making_charge_percent)
SELECT v.name, v.category, v.image_url, v.stock, v.purity, v.weight, v.making FROM v
WHERE NOT EXISTS (SELECT 1 FROM product p WHERE p.name = v.name);
COMMIT;
"""
    SQL.parent.mkdir(parents=True, exist_ok=True)
    SQL.write_text(sql, encoding="utf-8")
    print(f"Generated {len(rows)} products and {len(CATEGORIES)*len(DESIGNS)*3} illustrations.")


if __name__ == "__main__":
    main()
