"""Read EPUB, Word (.docx) and PDF books into chapters of plain paragraphs.

A book becomes {"title", "author", "cover": bytes|None, "chapters": [{"title", "paras": [str]}]}.
Only the standard library is used, except pypdf for PDFs.
"""
import html
import io
import posixpath
import urllib.parse
import re
import zipfile
from html.parser import HTMLParser
from xml.etree import ElementTree as ET

BLOCK = {"p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "br", "tr", "section", "pre"}
HEAD = {"h1", "h2", "h3"}
SKIP = {"script", "style", "head", "title", "nav"}


def clean(s):
    s = html.unescape(s).replace("­", "").replace("\xa0", " ")
    return re.sub(r"\s+", " ", s).strip()


IMG = "\x00IMG:"  # a paragraph that is a picture: IMG + its path inside the EPUB


class _Html(HTMLParser):
    """Collects paragraphs and the first heading of one XHTML file."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.paras, self.buf, self.skip, self.heading, self.in_head = [], [], 0, None, 0

    def flush(self):
        t = clean("".join(self.buf))
        self.buf = []
        if t:
            if self.in_head and self.heading is None:
                self.heading = t
            self.paras.append(t)

    def handle_starttag(self, tag, attrs):
        if tag in ("img", "image") and not self.skip:  # pictures stay in the book, in their place
            a = dict(attrs)
            src = a.get("src") or a.get("xlink:href") or a.get("href")
            if src and not src.startswith("data:"):
                self.flush()
                self.paras.append(IMG + src)
            return
        if tag in SKIP:
            self.skip += 1
        elif tag in BLOCK:
            self.flush()
            if tag in HEAD:
                self.in_head += 1

    def handle_endtag(self, tag):
        if tag in SKIP:
            self.skip = max(0, self.skip - 1)
        elif tag in BLOCK:
            self.flush()
            if tag in HEAD:
                self.in_head = max(0, self.in_head - 1)

    def handle_data(self, data):
        if not self.skip:
            self.buf.append(data)

    def close(self):
        super().close()
        self.flush()


def _ns(tag):
    return tag.split("}")[-1]


def read_epub(data):
    z = zipfile.ZipFile(io.BytesIO(data))
    cont = ET.fromstring(z.read("META-INF/container.xml"))
    opf_path = next(e.get("full-path") for e in cont.iter() if _ns(e.tag) == "rootfile")
    base = posixpath.dirname(opf_path)
    opf = ET.fromstring(z.read(opf_path))
    meta = {}
    cover_id = None
    for e in opf.iter():
        n = _ns(e.tag)
        if n in ("title", "creator") and n not in meta and (e.text or "").strip():
            meta[n] = clean(e.text)
        if n == "meta" and e.get("name") == "cover":
            cover_id = e.get("content")
    items, spine, cover_href = {}, [], None
    for e in opf.iter():
        n = _ns(e.tag)
        if n == "item":
            items[e.get("id")] = e.get("href")
            if "cover-image" in (e.get("properties") or "") or (cover_id and e.get("id") == cover_id):
                cover_href = e.get("href")
        elif n == "itemref" and e.get("linear") != "no":
            spine.append(e.get("idref"))
    cover = None
    if cover_href:
        try:
            cover = z.read(posixpath.normpath(posixpath.join(base, cover_href)))
        except KeyError:
            pass
    nav_href = next((e.get("href") for e in opf.iter() if _ns(e.tag) == "item" and "nav" in (e.get("properties") or "").split()), None)
    ncx_href = next((e.get("href") for e in opf.iter() if _ns(e.tag) == "item" and (e.get("media-type") or "") == "application/x-dtbncx+xml"), None)
    toc = _read_toc(z, base, nav_href, ncx_href)
    spine_files = [posixpath.normpath(posixpath.join(base, (items.get(i) or "").split("#")[0])) for i in spine]
    chapters, images = [], {}
    for si, idref in enumerate(spine):
        href = items.get(idref)
        if not href or (nav_href and href.split("#")[0] == nav_href):
            continue  # 0.15.4: the contents page is not read aloud
        try:
            raw = z.read(posixpath.normpath(posixpath.join(base, href.split("#")[0])))
        except KeyError:
            continue
        p = _Html()
        p.feed(raw.decode("utf-8", "replace"))
        p.close()
        hdir = posixpath.dirname(posixpath.normpath(posixpath.join(base, href.split("#")[0])))
        keep = []
        for x in p.paras:
            if x.startswith(IMG):
                ip = posixpath.normpath(posixpath.join(hdir, urllib.parse.unquote(x[len(IMG):].split("#")[0])))
                if cover_href and ip == posixpath.normpath(posixpath.join(base, cover_href)):
                    continue  # the cover is shown already
                try:
                    images[ip] = z.read(ip)
                except KeyError:
                    continue
                x = IMG + ip
            keep.append(x)
        p.paras = keep
        words = sum(len(x.split()) for x in p.paras if not x.startswith(IMG))
        has_img = any(x.startswith(IMG) for x in p.paras)
        if words < 3 and not has_img:
            continue  # blank pages (a page with only a picture is kept and joined to the next chapter)
        title = p.heading or "Section %d" % (len(chapters) + 1)
        # tiny front-matter pages (copyright, dedication) are joined to the next chapter
        if chapters and chapters[-1].get("small"):
            prev = chapters.pop()
            p.paras = prev["paras"] + p.paras  # 0.15.4: keeps this page's place (si), so a series' first chapter stays in its part
            if title.startswith("Section ") and prev["title"] and not prev["title"].startswith("Section "):
                title = prev["title"]
        chapters.append({"title": title[:120], "paras": p.paras, "small": words < 60, "si": si})
    for c in chapters:
        c.pop("small", None)
    book = {"title": meta.get("title", ""), "author": meta.get("creator", ""), "cover": cover, "chapters": chapters, "images": images}
    parts = _omnibus_parts(toc, spine_files, chapters)
    for c in chapters:
        c.pop("si", None)
    if parts:
        book["parts"] = parts
    return book


def _read_toc(z, base, nav_href, ncx_href):
    """Table of contents as [(title, file, [children...])]; empty if it can't be read."""
    def tree_nav(el, folder):
        out = []
        for li in [c for c in el if _ns(c.tag) == "li"]:
            a = next((x for x in li.iter() if _ns(x.tag) in ("a", "span")), None)
            sub = next((x for x in li if _ns(x.tag) == "ol"), None)
            title = clean("".join(a.itertext())) if a is not None else ""
            href = a.get("href", "") if a is not None else ""
            f = posixpath.normpath(posixpath.join(folder, href.split("#")[0])) if href else None
            out.append((title, f, tree_nav(sub, folder) if sub is not None else []))
        return out

    def tree_ncx(el, folder):
        out = []
        for np_ in [c for c in el if _ns(c.tag) == "navPoint"]:
            label = next((x for x in np_.iter() if _ns(x.tag) == "text"), None)
            src = next((x.get("src") for x in np_ if _ns(x.tag) == "content"), "") or ""
            f = posixpath.normpath(posixpath.join(folder, src.split("#")[0])) if src else None
            out.append((clean(label.text or "") if label is not None else "", f, tree_ncx(np_, folder)))
        return out
    try:
        if nav_href:
            path = posixpath.normpath(posixpath.join(base, nav_href))
            raw = z.read(path).decode("utf-8", "replace")
            raw = re.sub(r"&(?!amp;|lt;|gt;|quot;|apos;|#)\w+;", " ", raw)
            root = ET.fromstring(raw)
            for nav in root.iter():
                if _ns(nav.tag) == "nav" and "toc" in " ".join(v for k, v in nav.attrib.items() if k.endswith("type")):
                    ol = next((x for x in nav.iter() if _ns(x.tag) == "ol"), None)
                    if ol is not None:
                        return tree_nav(ol, posixpath.dirname(path))
        if ncx_href:
            path = posixpath.normpath(posixpath.join(base, ncx_href))
            root = ET.fromstring(z.read(path))
            nm = next((x for x in root.iter() if _ns(x.tag) == "navMap"), None)
            if nm is not None:
                return tree_ncx(nm, posixpath.dirname(path))
    except Exception:
        pass
    return []


BOOKISH = re.compile(r"^\s*(book|volume|vol\.|part)\b", re.I)


def _omnibus_parts(toc, spine_files, chapters):
    """One file holding several books: top-level TOC entries that each hold chapters (e.g. 'Book One', 'Volume 2').
    Returns [{"title", "chapters"}] or None."""
    top = [t for t in toc if t[1]]
    if len(top) == 1 and len(top[0][2]) >= 2:  # everything under one wrapper entry
        top = [t for t in top[0][2] if t[1]]
    big = [t for t in top if len(t[2]) >= 2]
    if len(big) < 2:
        return None
    if not (sum(1 for t in big if BOOKISH.match(t[0])) >= 2 or len(big) == len(top) and len(big) <= 12 and all(len(t[2]) >= 3 for t in big)):
        return None
    starts = []
    for t in big:
        if t[1] in spine_files:
            starts.append((spine_files.index(t[1]), t[0]))
    starts.sort()
    if len(starts) < 2:
        return None
    parts = []
    for k, (si, title) in enumerate(starts):
        end = starts[k + 1][0] if k + 1 < len(starts) else 10 ** 9
        chs = [c for c in chapters if si <= c["si"] < end]
        if chs:
            parts.append({"title": title[:120], "chapters": [dict(c) for c in chs]})
    for p in parts:
        for c in p["chapters"]:
            c.pop("si", None)
    return parts if len(parts) >= 2 else None


W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"


def read_docx(data):
    z = zipfile.ZipFile(io.BytesIO(data))
    doc = ET.fromstring(z.read("word/document.xml"))
    title = author = ""
    try:
        core = ET.fromstring(z.read("docProps/core.xml"))
        for e in core:
            if _ns(e.tag) == "title" and e.text:
                title = clean(e.text)
            if _ns(e.tag) == "creator" and e.text:
                author = clean(e.text)
    except KeyError:
        pass
    chapters, cur = [], {"title": "Beginning", "paras": []}
    for p in doc.iter(W + "p"):
        style = ""
        ps = p.find(W + "pPr/" + W + "pStyle")
        if ps is not None:
            style = (ps.get(W + "val") or "").lower()
        text = clean("".join(t.text or "" for t in p.iter(W + "t")))
        if not text:
            continue
        if style in ("title",) and not title:
            title = text
            continue
        if style in ("heading1", "heading2", "heading 1", "heading 2"):
            if cur["paras"]:
                chapters.append(cur)
            cur = {"title": text[:120], "paras": [text]}
            continue
        cur["paras"].append(text)
    if cur["paras"]:
        chapters.append(cur)
    return {"title": title, "author": author, "cover": None, "chapters": chapters}


HEADLINE = re.compile(r"(?i)^(chapter|part|book|prologue|epilogue)\b[\w .:-]{0,40}$")


def read_pdf(data):
    from pypdf import PdfReader

    r = PdfReader(io.BytesIO(data))
    info = r.metadata or {}
    pages, images, seen, cover = [], {}, set(), None
    for pn, pg in enumerate(r.pages):
        try:
            text = pg.extract_text() or ""
        except Exception:
            text = ""
        try:  # 0.8.8: PDF pictures too, at the end of their page (needs Pillow for some kinds)
            for k, im in enumerate(pg.images):
                ext = im.name.rsplit(".", 1)[-1].lower().replace("jpeg", "jpg") if "." in im.name else ""
                data = im.data
                if ext not in ("jpg", "png", "gif", "webp") or len(data) < 3000:
                    continue
                h = hash(data)
                if h in seen:  # the same little ornament on many pages
                    continue
                seen.add(h)
                if pn == 0 and cover is None and ext == "jpg":
                    cover = data
                    continue
                key = "pdf/p%04d_%d.%s" % (pn + 1, k, ext)
                images[key] = data
                text += "\n\n" + IMG + key + "\n\n"
        except Exception:
            pass
        pages.append(text)

    lens = sorted(len(l.strip()) for pg in pages for l in pg.split("\n") if len(l.strip()) > 20)
    full = lens[int(len(lens) * 0.8)] if lens else 70  # a full line on this book's pages

    def paras_of(text, fine=False):
        """fine (0.9.7, for showing the text): a line much shorter than a full line ends its paragraph, so a contents
        page or short lines don't run together. The recording keeps the old way so older recordings still match."""
        out = []
        for block in re.split(r"\n\s*\n", text):
            if block.strip().startswith(IMG):
                out.append(block.strip())
                continue
            lines = [l.strip() for l in block.split("\n")]
            lines = [l for l in lines if l and not re.fullmatch(r"\d{1,4}", l)]  # drop page numbers
            if not lines:
                continue
            # join lines; a line ending a sentence followed by a short line starts a new paragraph
            buf = ""
            for l in lines:
                if HEADLINE.match(l):
                    if buf:
                        out.append(clean(buf))
                    out.append(clean(l))
                    buf = ""
                    continue
                if buf.endswith("-") and not buf.endswith(" -"):
                    buf = buf[:-1] + l
                else:
                    buf = (buf + " " + l).strip()
                if (re.search(r"[.!?\"”]$", l) and len(l) < 55) or (fine and len(l) < full * 0.7 and not l.endswith("-")):
                    out.append(clean(buf))
                    buf = ""
            if buf:
                out.append(clean(buf))
        # a paragraph cut by a page break is joined back together
        joined = []
        for para in out:
            if joined and not joined[-1].startswith(IMG) and not HEADLINE.match(joined[-1]) and not re.search(r"[.!?:\"\u201d\u2019)]$", joined[-1]) and para[:1].islower():
                joined[-1] += " " + para
            else:
                joined.append(para)
        return joined

    items = []  # (level, page, title) from the contents list, inner levels too (0.8.8)

    def walk(ol, lvl):
        for o in ol:
            if isinstance(o, list):
                walk(o, lvl + 1)
            else:
                try:
                    items.append((lvl, r.get_destination_page_number(o), clean(o.title)))
                except Exception:
                    pass
    try:
        walk(r.outline, 0)
    except Exception:
        items = []
    while items and sum(1 for x in items if x[0] == 0) == 1 and any(x[0] == 1 for x in items):
        items = [(l - 1, n, t) for l, n, t in items if l > 0]  # one wrapper entry around everything
    parts = None
    tops = [i for i, x in enumerate(items) if x[0] == 0]
    kids = [sum(1 for x in items[a + 1:(tops[k + 1] if k + 1 < len(tops) else len(items))] if x[0] == 1) for k, a in enumerate(tops)]
    if sum(1 for n in kids if n >= 3) >= 2:  # several books, each with its own chapters
        flat = []
        for k, a in enumerate(tops):
            end = tops[k + 1] if k + 1 < len(tops) else len(items)
            chs = [x for x in items[a + 1:end] if x[0] == 1]
            kk = k
            if not chs and k + 1 < len(tops) and kids[k + 1] and _chap_num(items[a][2]) is not None:
                kk = k + 1  # 0.15.3: "Chapter 1" listed beside the parts (not inside one): it belongs to the next part
            first = chs[0][1] if chs else None
            if (first is None or first > items[a][1]) and kk == k:
                flat.append((items[a][1], items[a][2], kk))
            elif kk != k:
                flat.append((items[a][1], items[a][2], kk))
            flat += [(n, t, k) for _, n, t in chs]
        flat.sort(key=lambda x: x[0])
        # 0.15.3: two entries on one page (e.g. a short Chapter 1 right under the Part title, or a chapter starting
        # half way down a page): cut the page at the entry's own heading instead of dropping the entry
        offs, base = [], 0
        for pg in pages:
            offs.append(base)
            base += len(pg) + 2
        alltext = "\n\n".join(pages)
        starts, prev = [], -1
        for n, t, k in flat:
            o = offs[n] if n < len(offs) else len(alltext)
            words = re.findall(r"\w+", t)[:6]
            if words and prev >= o:  # only when the entry before starts on this same page
                m = re.compile(r"\W+".join(map(re.escape, words)), re.I).search(alltext, max(o, prev + 1), (offs[n + 1] if n + 1 < len(offs) else len(alltext)))
                if m:
                    o = m.start()
            if o <= prev:
                continue  # its heading could not be found after the one before: keep it joined to that one
            starts.append((o, t, k))
            prev = o
        parts = []
        for i, (o, t, k) in enumerate(starts):
            end = starts[i + 1][0] if i + 1 < len(starts) else len(alltext)
            ps = paras_of(alltext[o:end])
            if not ps:
                continue
            while len(parts) <= k:
                parts.append({"title": items[tops[len(parts)]][2][:120] or "Book %d" % (len(parts) + 1), "chapters": []})
            parts[k]["chapters"].append({"title": t[:120] or "Chapter", "paras": ps, "layout": paras_of(alltext[o:end], True)})
        parts = [p for p in parts if p["chapters"]]
        if len(parts) < 2:
            parts = None
    starts = sorted({n: t for l, n, t in items if l == 0}.items())
    chapters = []
    if len(starts) >= 2:
        if starts[0][0] > 0:
            starts.insert(0, (0, "Beginning"))
        for i, (n, t) in enumerate(starts):
            end = starts[i + 1][0] if i + 1 < len(starts) else len(pages)
            ps = paras_of("\n\n".join(pages[n:end]))
            if ps:
                chapters.append({"title": t[:120] or "Part %d" % (i + 1), "paras": ps, "layout": paras_of("\n\n".join(pages[n:end]), True)})
    else:
        # no table of contents: start a chapter at lines like "Chapter 3" / "CHAPTER III" / "Part One"
        allp = paras_of("\n\n".join(pages))
        cur = None
        for para in allp:
            if HEADLINE.match(para):
                cur = {"title": para[:120], "paras": [para]}
                chapters.append(cur)
            elif cur is None:
                cur = {"title": "Beginning", "paras": [para]}
                chapters.append(cur)
            else:
                cur["paras"].append(para)
        if len(chapters) >= 2:
            pages = []
        else:
            chapters = []
        step = 10
        for i in range(0, len(pages), step):
            ps = paras_of("\n\n".join(pages[i:i + step]))
            if ps:
                chapters.append({"title": "Pages %d-%d" % (i + 1, min(i + step, len(pages))), "paras": ps, "layout": paras_of("\n\n".join(pages[i:i + step]), True)})
    def tag(k):
        v = clean(str(info.get(k) or ""))
        return "" if v.lower() in ("(anonymous)", "anonymous", "unknown", "untitled") else v

    b = {"title": tag("/Title"), "author": tag("/Author"), "cover": cover, "chapters": chapters, "images": images}
    if parts:
        b["parts"] = parts
        b["chapters"] = [c for p in parts for c in p["chapters"]]
    return b


def read_book(name, data):
    ext = name.lower().rsplit(".", 1)[-1]
    if ext == "epub":
        b = read_epub(data)
    elif ext == "docx":
        b = read_docx(data)
    elif ext == "pdf":
        b = read_pdf(data)
    else:
        raise ValueError("Only EPUB, PDF and Word (.docx) books can be recorded.")
    if not b["title"]:
        b["title"] = re.sub(r"[_]+", " ", name.rsplit(".", 1)[0]).strip()
    if not b["chapters"]:
        raise ValueError("No text found in this book. (A scanned PDF has pictures of pages, not text.)")
    if not b.get("parts"):
        _split_giant(b)
    if not b.get("parts"):
        _split_restarts(b)
    return b


NUMS = {w: i + 1 for i, w in enumerate("one two three four five six seven eight nine ten eleven twelve thirteen fourteen "
                                         "fifteen sixteen seventeen eighteen nineteen twenty".split())}


def _chap_num(title):
    m = CHAP_LINE.match(title or "")
    if not m:
        m = re.match(r"^\s*(\d{1,3})\b", title or "")
        return int(m.group(1)) if m else None
    w = m.group(2).lower()
    if w.isdigit():
        return int(w)
    if w in NUMS:
        return NUMS[w]
    if re.fullmatch(r"[ivxlc]+", w):
        val, prev = 0, 0
        for ch in reversed(w):
            v = {"i": 1, "v": 5, "x": 10, "l": 50, "c": 100}[ch]
            val, prev = (val - v, prev) if v < prev else (val + v, v)
        return val
    return None


def _split_restarts(b):
    """0.8.8: a collection whose contents list doesn't mark the books (e.g. 'The Complete Series'): a new book starts
    where the chapter numbers go back to 1. The pages just before it (its title page, prologue) go with it."""
    chs = b["chapters"]
    nums = [_chap_num(c["title"]) for c in chs]
    cuts, count = [0], 0
    for i, n in enumerate(nums):
        if n == 1 and count >= 3:
            j = i
            while j > cuts[-1] + 1 and nums[j - 1] is None:
                j -= 1
            cuts.append(j)
            count = 0
        if n is not None:
            count += 1
    if len(cuts) < 2:
        return
    parts = []
    for k, a in enumerate(cuts):
        part = chs[a:(cuts[k + 1] if k + 1 < len(cuts) else len(chs))]
        name = next((c["title"] for c in part if _chap_num(c["title"]) is None and not c["title"].startswith(("Section ", "Beginning", "Pages "))), None)
        parts.append({"title": (name or "Book %d" % (k + 1))[:120], "chapters": part})
    b["parts"] = parts


CHAP_LINE = re.compile(r"^\s*(chapter|chap\.)\s+([0-9]+|[ivxlc]+|one|two|three|four|five|six|seven|eight|nine|ten|"
                       r"eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty[\w-]*|thirty[\w-]*)\b", re.I)


def _split_giant(b):
    """A 'chapter' that is really a whole book (e.g. a series in one file whose contents list only names the books):
    cut it at its 'Chapter N' lines. Two or more such books become separate books shown as a series."""
    out_parts = []
    for c in b["chapters"]:
        if sum(len(p) for p in c["paras"]) < 60000:
            out_parts.append(None)
            continue
        subs, cur = [], None
        for p in c["paras"]:
            if len(p) < 120 and CHAP_LINE.match(p):
                cur = {"title": p.strip()[:120], "paras": []}
                subs.append(cur)
                continue
            if cur is None:
                cur = {"title": c["title"], "paras": []}
                subs.append(cur)
            cur["paras"].append(p)
        subs = [x for x in subs if x["paras"]]
        out_parts.append({"title": c["title"], "chapters": subs} if len(subs) >= 3 else None)
    giants = [x for x in out_parts if x]
    if giants:
        b["unsplit"] = list(b["chapters"])  # kept: a book half-recorded before splitting carries on unsplit
    if len(giants) >= 2:
        b["parts"] = giants
    elif len(giants) == 1 and len(b["chapters"]) == 1:
        b["chapters"] = giants[0]["chapters"]


ABBR = {"mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "mt", "vs", "etc", "no", "vol", "ch", "fig", "gen", "col",
        "capt", "lt", "sgt", "rev", "fr", "gov", "pres", "messrs", "e.g", "i.e", "a.m", "p.m"}


def sentences(para, limit=300):
    """Split a paragraph into sentences; very long ones are cut at commas/semicolons."""
    out, start = [], 0
    for m in re.finditer(r"[.!?…]+[\"'”’)\]]*(?=\s+|$)", para):
        end = m.end()
        before = para[start:m.start()].split()
        word = (before[-1] if before else "").lower().strip("\"'(“‘")
        if m.group().startswith(".") and (word in ABBR or (len(word) == 1 and word.isalpha())):
            continue  # "Mr." or an initial like "J."
        s = para[start:end].strip()
        if s:
            out.append(s)
        start = end
    rest = para[start:].strip()
    if rest:
        out.append(rest)
    final = []
    for s in out:
        while len(s) > limit:
            cut = max(s.rfind(c, 0, limit) for c in (", ", "; ", ": ", " —", " - "))
            if cut < limit // 3:
                cut = s.rfind(" ", 0, limit)
            if cut <= 0:
                break
            final.append(s[:cut + 1].strip())
            s = s[cut + 1:].strip()
        if s:
            final.append(s)
    return final


# ---------------------------------------------------------------- text the voice can read
ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen " \
       "seventeen eighteen nineteen".split()
TENS = "_ _ twenty thirty forty fifty sixty seventy eighty ninety".split()


def num_words(n):
    if n < 20:
        return ONES[n]
    if n < 100:
        return TENS[n // 10] + ("-" + ONES[n % 10] if n % 10 else "")
    if n < 1000:
        return ONES[n // 100] + " hundred" + (" and " + num_words(n % 100) if n % 100 else "")
    for size, word in ((10 ** 9, "billion"), (10 ** 6, "million"), (1000, "thousand")):
        if n >= size:
            rest = n % size
            return num_words(n // size) + " " + word + (" " + num_words(rest) if rest else "")
    return str(n)


def year_words(n):
    hi, lo = divmod(n, 100)
    if lo == 0:
        return num_words(hi) + " hundred"
    if hi % 10 == 0 and lo < 10:  # 2005 -> two thousand five
        return num_words(n)
    return num_words(hi) + " " + ("oh " + ONES[lo] if lo < 10 else num_words(lo))


SAY_ABBR = [(r"\bMr\.", "Mister"), (r"\bMrs\.", "Missus"), (r"\bMs\.", "Miz"), (r"\bDr\.", "Doctor"),
            (r"\bProf\.", "Professor"), (r"\bSt\.(?= [A-Z])", "Saint"), (r"\bMt\.", "Mount"), (r"\bvs\.", "versus"),
            (r"\betc\.", "et cetera"), (r"\bJr\.", "Junior"), (r"\bSr\.", "Senior"), (r"\bCapt\.", "Captain"),
            (r"\bLt\.", "Lieutenant"), (r"\bSgt\.", "Sergeant"), (r"\bGen\.", "General"), (r"\bRev\.", "Reverend")]


def speakable(s):
    """Spell out what voice models read badly: Mr., years, numbers, %, $."""
    for pat, rep in SAY_ABBR:
        s = re.sub(pat, rep, s)
    s = re.sub(r"\$(\d[\d,]*)(?!\.\d)", lambda m: num_words(int(m.group(1).replace(",", ""))) + " dollars", s)
    s = re.sub(r"\b(\d{1,3}(?:,\d{3})+)\b", lambda m: num_words(int(m.group(1).replace(",", ""))), s)
    s = re.sub(r"(\d)%", r"\1 percent", s)
    s = re.sub(r"\b(1[1-9]|20)(\d0)s\b", lambda m: year_words(int(m.group(1) + m.group(2)))[:-1] + "ies"
               if not m.group(2).endswith("00") else year_words(int(m.group(1) + m.group(2))) + "s", s)
    s = re.sub(r"\b(1[1-9]\d\d|20\d\d)\b", lambda m: year_words(int(m.group(1))), s)
    s = re.sub(r"\b(\d+)(st|nd|rd|th)\b", lambda m: ordinal(int(m.group(1))), s)
    s = re.sub(r"\b\d{1,9}\b", lambda m: num_words(int(m.group())), s)
    s = s.replace("[", "").replace("]", "")
    s = re.sub(r"[*_~#=•·◆◇■□●○★☆^|<>{}\\/]+|[-–—]{2,}", " ", s)  # 0.9.8 (Su): signs and lines are never spoken
    s = re.sub(r"\s*(?:\.\s*){2,}|\s*…+", ", ", s)  # 0.9.7: "..." made the voice babble for minutes
    s = re.sub(r"(,\s*)+", ", ", s).strip(" ,")
    return s if re.search(r"[A-Za-z0-9]", s) else ""


def ordinal(n):
    w = num_words(n)
    special = {"one": "first", "two": "second", "three": "third", "five": "fifth", "eight": "eighth", "nine": "ninth",
               "twelve": "twelfth"}
    last = re.split(r"[ -]", w)[-1]
    if last in special:
        return w[: len(w) - len(last)] + special[last]
    if last.endswith("y"):
        return w[:-1] + "ieth"
    return w + "th"
