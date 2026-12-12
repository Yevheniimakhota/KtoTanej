"""Rozpoznawanie tekstu ze stron gazetek, które są samymi obrazkami (Biedronka, Auchan …).

Strona PDF → obrazek (pdftoppm, ok. 1300 px szerokości) → RapidOCR (modele PP-OCR, działa na CPU)
→ wiersze tekstu z położeniem w pikselach. Program ma sens tylko w zadaniu GitHub Actions:
pakiety rapidocr i onnxruntime instaluje krok „Narzędzia OCR”.
"""
import io
import re
import subprocess

TARGET_WIDTH = 1300


def page_sizes(pdf):
    """[(szerokość, wysokość)] stron w punktach."""
    out = subprocess.run(["pdfinfo", "-f", "1", "-l", "9999", pdf], capture_output=True, text=True, check=True,
                         timeout=120).stdout
    sizes = [(float(m[1]), float(m[2])) for m in re.finditer(r"Page\s+\d+\s+size:\s+([\d.]+) x ([\d.]+)", out)]
    if not sizes:
        m = re.search(r"Page size:\s+([\d.]+) x ([\d.]+)", out)
        pages = int(re.search(r"Pages:\s+(\d+)", out)[1])
        sizes = [(float(m[1]), float(m[2]))] * pages
    return sizes


def render(pdf, page, width_pt):
    """Strona jako obrazek RGB (numpy) i użyta rozdzielczość."""
    from PIL import Image
    import numpy as np
    dpi = max(60, min(300, round(TARGET_WIDTH * 72 / width_pt)))
    png = subprocess.run(["pdftoppm", "-f", str(page), "-l", str(page), "-r", str(dpi), "-png", pdf],
                         capture_output=True, check=True, timeout=180).stdout
    return np.array(Image.open(io.BytesIO(png)).convert("RGB")), dpi


class Ocr:
    def __init__(self):
        self._engine = None

    @property
    def engine(self):
        if self._engine is None:
            from rapidocr import RapidOCR
            self._engine = RapidOCR(params={"Rec.lang_type": "pl", "Global.log_level": "warning"})
        return self._engine

    def image_lines(self, image):
        r = self.engine(image)
        out = []
        if r is None or r.boxes is None:
            return out
        for box, text, score in zip(r.boxes, r.txts, r.scores):
            xs = [float(p[0]) for p in box]
            ys = [float(p[1]) for p in box]
            t = str(text).strip()
            if t:
                out.append(dict(text=t, x0=min(xs), y0=min(ys), x1=max(xs), y1=max(ys), score=round(float(score), 3)))
        return out

    def tag_reads(self, image, box):
        """Drugi i trzeci odczyt dużej ceny oraz kształty jej cyfr.

        Kolorowy odczyt całej strony myli czasem cyfry w stylizowanej czcionce („9,89” → „686”). Czytamy więc
        jeszcze wycinek w odcieniach szarości i sam biały druk (czarny na białym), a do tego liczymy dziurki
        w cyfrach (6 ma ją na dole, 9 u góry, 8 dwie, 0 i 4 w środku) – tego OCR nie zmyśli.
        Zwraca {"reads": [napis, napis], "shapes": [[dziurki cyfr od lewej], …]} (kształty dla obu polaryzacji)."""
        import numpy as np
        h, w = image.shape[:2]
        bh = box["y1"] - box["y0"]
        pad = int(0.25 * bh)
        x0, y0 = max(0, int(box["x0"]) - pad), max(0, int(box["y0"]) - pad)
        x1, y1 = min(w, int(box["x1"]) + pad), min(h, int(box["y1"]) + pad)
        crop = image[y0:y1, x0:x1].astype(np.int16)
        if crop.size == 0:
            return dict(reads=[], shapes=[])
        gray = (0.299 * crop[..., 0] + 0.587 * crop[..., 1] + 0.114 * crop[..., 2]).astype(np.uint8)
        white = np.where((crop[..., 0] > 200) & (crop[..., 1] > 200) & (crop[..., 2] > 200), 0, 255).astype(np.uint8)
        reads = []
        for variant in (gray, white):
            rgb = np.ascontiguousarray(np.stack([variant] * 3, axis=-1))
            lines = [ln for ln in self.image_lines(rgb) if re.fullmatch(r"[\d\s,.°*]+", ln["text"])]
            if not lines:
                reads.append("")
                continue
            top = max(ln["y1"] - ln["y0"] for ln in lines)
            big = sorted((ln for ln in lines if ln["y1"] - ln["y0"] >= 0.3 * top), key=lambda ln: ln["x0"])
            reads.append("".join(ln["text"] for ln in big))
        inner = gray[int(box["y0"]) - y0:int(box["y1"]) - y0, :]
        return dict(reads=reads, shapes=glyph_holes(inner, bh, int(box["x0"]) - x0, int(box["x1"]) - x0))

    def pdf_pages(self, pdf):
        """Dla każdej strony: {width, height, lines} (piksele obrazka)."""
        pages = []
        for no, (w, _h) in enumerate(page_sizes(pdf), 1):
            image, _dpi = render(pdf, no, w)
            pages.append(dict(width=image.shape[1], height=image.shape[0], lines=self.image_lines(image)))
        return pages


def glyph_holes(gray, box_h, bx0, bx1):
    """Cyfry dużej ceny jako znaki z dziurkami: dla jasnego i ciemnego druku lista [„u”, „ul”, „”, …] od lewej
    (u – dziurka u góry, l – na dole, c – w środku). Liczy tylko duże znaki wewnątrz ramki odczytu."""
    import cv2
    out = []
    _, bw = cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
    for fg in (bw, 255 - bw):
        n, lab, st, _ = cv2.connectedComponentsWithStats(fg, connectivity=8)
        comps = []
        for i in range(1, n):
            x, y, w, h, _a = st[i]
            if h < 0.28 * box_h or h > 1.1 * box_h or w > 1.1 * box_h or not (bx0 - 3 <= x + w / 2 <= bx1 + 3):
                continue
            mask = (lab[y:y + h, x:x + w] == i).astype("uint8") * 255
            cnts, hier = cv2.findContours(mask, cv2.RETR_CCOMP, cv2.CHAIN_APPROX_SIMPLE)
            holes = []
            if hier is not None:
                for j, rel in enumerate(hier[0]):
                    if rel[3] < 0:
                        continue
                    hx, hy, hw, hh = cv2.boundingRect(cnts[j])
                    if hw * hh < 0.01 * w * h:
                        continue
                    cy = (hy + hh / 2) / h
                    holes.append("u" if cy < 0.42 else "l" if cy > 0.58 else "c")
            comps.append((int(x), "".join(sorted(holes, key="ucl".index))))
        out.append([hole for _x, hole in sorted(comps)])
    return out
