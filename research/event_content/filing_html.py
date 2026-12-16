"""Read visible blocks and source-addressable HTML table cells without executing HTML."""
from dataclasses import dataclass, field
from html.parser import HTMLParser
import re


def compact(text):
    return " ".join(text.split())


@dataclass
class Element:
    tag: str
    start: int
    end: int
    attrs: dict = field(default_factory=dict)
    content: list = field(default_factory=list)

    @property
    def text(self):
        return compact("".join(part.text if isinstance(part, Element) else part
                               for part in self.content))


VOID = set("area base br col embed hr img input link meta param source track wbr".split())
BLOCK = set("p div h1 h2 h3 h4 h5 h6 li blockquote center section".split())
HIDDEN = {"style", "script", "head", "template", "ix:hidden"}


class FilingHTML(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=True)
        self.offsets = [0] + [m.end() for m in re.finditer("\n", html)]
        self.root = Element("root", 0, len(html))
        self.stack = [self.root]
        self.hidden = None
        self.feed(html)
        self.close()
        self.finish(1, len(html))

    def source_offset(self):
        line, column = self.getpos()
        return self.offsets[line - 1] + column

    def finish(self, depth, end):
        for node in self.stack[depth:]:
            node.end = end
        del self.stack[depth:]

    def handle_starttag(self, tag, attrs):
        if self.hidden:
            return
        if tag in HIDDEN:
            self.hidden = tag
            return
        attrs = dict(attrs)
        start = self.source_offset()
        if tag == "br":
            self.stack[-1].content.append(" ")
        if tag in VOID:
            return
        if tag in {"td", "th", "tr"}:
            closing = {"td", "th", "tr"} if tag == "tr" else {"td", "th"}
            for i in range(len(self.stack) - 1, 0, -1):
                if self.stack[i].tag in {"table", "tr"} - closing:
                    break
                if self.stack[i].tag in closing:
                    self.finish(i, start)
        if len(self.stack) >= 128:
            raise ValueError("Excessive HTML nesting")
        node = Element(tag, start, start + len(self.get_starttag_text()), attrs)
        self.stack[-1].content.append(node)
        self.stack.append(node)

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)
        self.handle_endtag(tag)

    def handle_endtag(self, tag):
        if self.hidden:
            if tag == self.hidden:
                self.hidden = None
            return
        for i in range(len(self.stack) - 1, 0, -1):
            if self.stack[i].tag == tag:
                self.finish(i, self.source_offset() + len(tag) + 3)
                return

    def handle_data(self, data):
        if self.hidden is None:
            self.stack[-1].content.append(data)


def visible_units(node):
    """Keep tables atomic and use the smallest suitable block for nearby prose."""
    if node.tag == "table":
        yield node
        return
    children = [part for part in node.content if isinstance(part, Element)]
    if any(child.tag in BLOCK or child.tag == "table" for child in children):
        pending = []
        for part in node.content:
            if isinstance(part, Element) and (part.tag in BLOCK or part.tag == "table"):
                if any(isinstance(x, Element) or x.strip() for x in pending):
                    yield Element(node.tag, node.start, node.end, content=pending)
                pending = []
                yield from visible_units(part)
            else:
                pending.append(part)
        if any(isinstance(x, Element) or x.strip() for x in pending):
            yield Element(node.tag, node.start, node.end, content=pending)
    elif node.tag in BLOCK:
        if node.text:
            yield node
    else:
        for child in children:
            yield from visible_units(child)


def table_rows(table):
    def rows(node):
        for part in node.content:
            if not isinstance(part, Element) or part.tag == "table":
                continue
            if part.tag == "tr":
                yield [cell for cell in part.content
                       if isinstance(cell, Element) and cell.tag in {"th", "td"}]
            elif part.tag in {"tbody", "thead", "tfoot"}:
                yield from rows(part)
    return list(rows(table))


def grid(table):
    """Expand positive spans and retain the original cell for every grid slot."""
    rows = table_rows(table)
    if len(rows) > 500:
        raise ValueError("Table has too many rows")
    slots = {}
    width = 0
    for y, cells in enumerate(rows):
        x = 0
        for cell in cells:
            while (y, x) in slots:
                x += 1
            height = int(cell.attrs.get("rowspan", "1"))
            length = int(cell.attrs.get("colspan", "1"))
            if height < 1 or length < 1 or y + height > len(rows) or x + length > 80:
                raise ValueError("Unsupported table span")
            for dy in range(height):
                for dx in range(length):
                    pos = y + dy, x + dx
                    if pos in slots:
                        raise ValueError("Overlapping table spans")
                    slots[pos] = cell
            x += length
        width = max(width, x)
    return [[slots.get((y, x)) for x in range(width)] for y in range(len(rows))]
