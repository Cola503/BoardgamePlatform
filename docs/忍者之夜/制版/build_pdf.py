import pathlib, subprocess, sys
import pymupdf

base = pathlib.Path(r"D:\Project\BoardgamePlatform\docs\忍者之夜")
parts = [base / "制版" / f"part{i}.html" for i in range(1, 5)]
html = "\n".join(p.read_text(encoding="utf-8") for p in parts)
src = base / "制版" / "忍者之夜-规则与开发方案.html"
src.write_text(html, encoding="utf-8", newline="\n")

raw = base / "制版" / "未加页码.pdf"
raw.unlink(missing_ok=True)
edge = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
url = "file:///" + str(src).replace("\\", "/")
subprocess.run([edge, "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
                "--virtual-time-budget=12000", f"--print-to-pdf={raw}", url],
               check=False, capture_output=True)

doc = pymupdf.open(raw)
n = doc.page_count
grey = (0.45, 0.48, 0.53)
rule = (0.78, 0.80, 0.84)
for i in range(1, n):
    page = doc[i]
    w, h = page.rect.width, page.rect.height
    page.draw_line(pymupdf.Point(40, h - 34), pymupdf.Point(w - 40, h - 34), color=rule, width=0.5)
    try:
        page.insert_text((40, h - 22), "忍者之夜　规则与开发方案",
                         fontname="china-s", fontsize=7.5, color=grey)
    except Exception:
        page.insert_text((40, h - 22), "BoardgamePlatform / Night of the Ninja / v1.0",
                         fontname="helv", fontsize=7.5, color=grey)
    page.insert_text((w - 96, h - 22), f"v1.0  |  {i + 1} / {n}", fontname="helv", fontsize=7.5, color=grey)

out = base / "忍者之夜-网页版规则与开发方案.pdf"
doc.save(out, garbage=4, deflate=True)
doc.close()
print(f"pages={n} size={out.stat().st_size / 1024 / 1024:.2f}MB out={out}")
