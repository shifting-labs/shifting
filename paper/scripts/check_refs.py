#!/usr/bin/env python3
"""Check every reference in references.bib against its published record.

Each entry needs a DOI, resolved through Crossref, or an arXiv ID, resolved
through arXiv's API; both are checked when both are given. The check fails
when a record is missing, when its title or first author differs from the
entry, when a \\cite key is not in the bib, or when a bib entry is never cited.
Titles are compared without case, accents, punctuation or LaTeX markup.

    python3 scripts/check_refs.py              # from paper/, needs network
    python3 scripts/check_refs.py --self-test  # offline check of the parsing
"""

import json
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

PAPER = Path(__file__).resolve().parent.parent
HEADERS = {"User-Agent": "paper-ref-check (python urllib)"}
ATOM = {"a": "http://www.w3.org/2005/Atom"}


def parse_bib(text):
    """Entries as {key: {field: value}}, with inner braces kept and spaces collapsed."""
    entries = {}
    for entry in re.finditer(r"@(\w+)\s*\{\s*([^,\s]+)\s*,", text):
        if entry.group(1).lower() in ("comment", "string", "preamble"):
            continue
        fields, i = {}, entry.end()
        while field := re.compile(r"\s*(\w+)\s*=\s*").match(text, i):
            i = field.end()
            if text[i] == "{":
                depth, j = 0, i
                while True:
                    depth += {"{": 1, "}": -1}.get(text[j], 0)
                    if depth == 0:
                        break
                    j += 1
                value, i = text[i + 1:j], j + 1
            elif text[i] == '"':
                j = text.index('"', i + 1)
                value, i = text[i + 1:j], j + 1
            else:
                bare = re.compile(r"[^,}\s]+").match(text, i)
                value, i = bare.group(), bare.end()
            fields[field.group(1).lower()] = " ".join(value.split())
            i = re.compile(r"\s*,?").match(text, i).end()
        entries[entry.group(2)] = fields
    return entries


def norm(text):
    """Letters and digits only: drops markup, LaTeX commands and accents."""
    text = re.sub(r"\\([oO])(?![A-Za-z])|[øØ]", "o", re.sub(r"<[^>]+>", " ", text))
    text = re.sub(r"\\[A-Za-z]+", "", text)
    text = re.sub(r"\\.", "", text)
    text = "".join(c for c in unicodedata.normalize("NFKD", text) if not unicodedata.combining(c))
    return re.sub(r"[^a-z0-9]", "", text.lower())


def first_family(authors):
    first = re.split(r"\s+and\s+", authors)[0]
    return first.split(",")[0] if "," in first else first.split()[-1]


def cited_keys():
    keys = set()
    for tex in PAPER.rglob("*.tex"):
        text = re.sub(r"(?<!\\)%.*", "", tex.read_text(encoding="utf-8"))
        for group in re.findall(r"\\[a-zA-Z]*cite[a-zA-Z]*\*?(?:\[[^\]]*\])*\{([^}]*)\}", text):
            keys.update(key.strip() for key in group.split(",") if key.strip())
    return keys


def fetch(url):
    for attempt in range(3):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=HEADERS), timeout=60) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code == 404 or attempt == 2:
                raise
        except urllib.error.URLError:
            if attempt == 2:
                raise
        time.sleep(5 * (attempt + 1))


def crossref(doi):
    """(title variants, first author's family name) of a DOI's Crossref record."""
    record = json.loads(fetch("https://api.crossref.org/works/" + urllib.parse.quote(doi)))["message"]
    title, subtitle = " ".join(record.get("title", [])), " ".join(record.get("subtitle", []))
    authors = record.get("author", [])
    first = next((a for a in authors if a.get("sequence") == "first"), authors[0] if authors else {})
    return {norm(title), norm(title + subtitle)}, first.get("family") or first.get("name", "")


def arxiv(ids):
    """{id: (title, first author's full name)} for arXiv IDs, in one request."""
    feed = ET.fromstring(fetch("https://export.arxiv.org/api/query?max_results=%d&id_list=%s" % (len(ids), ",".join(ids))))
    found = {}
    for entry in feed.findall("a:entry", ATOM):
        name = entry.find("a:author/a:name", ATOM)
        if name is not None:
            found[re.sub(r"v\d+$", "", entry.find("a:id", ATOM).text.rsplit("/abs/", 1)[-1])] = (entry.find("a:title", ATOM).text, name.text)
    return found


def main():
    bib = parse_bib((PAPER / "references.bib").read_text(encoding="utf-8"))
    cited = cited_keys()
    problems = [f"{key}: cited but not in references.bib" for key in sorted(cited - bib.keys())]
    problems += [f"{key}: in references.bib but never cited" for key in sorted(bib.keys() - cited)]
    eprints = sorted(fields["eprint"] for fields in bib.values() if "eprint" in fields)
    papers = arxiv(eprints) if eprints else {}
    for key, fields in sorted(bib.items()):
        title, family = norm(fields.get("title", "")), norm(first_family(fields.get("author", "")))
        if "doi" not in fields and "eprint" not in fields:
            problems.append(f"{key}: no doi or eprint")
            continue
        if "doi" in fields:
            try:
                titles, author = crossref(fields["doi"])
            except Exception as error:
                problems.append(f"{key}: doi {fields['doi']}: {error}")
            else:
                if title not in titles:
                    problems.append(f"{key}: Crossref title differs: {sorted(titles)[0]!r} vs bib {title!r}")
                if norm(author) != family:
                    problems.append(f"{key}: Crossref first author {author!r} vs bib {family!r}")
                time.sleep(0.2)
        if "eprint" in fields:
            if fields["eprint"] not in papers:
                problems.append(f"{key}: arXiv {fields['eprint']} not found")
                continue
            found_title, found_author = papers[fields["eprint"]]
            if norm(found_title) != title:
                problems.append(f"{key}: arXiv title differs: {norm(found_title)!r} vs bib {title!r}")
            if not norm(found_author).endswith(family):
                problems.append(f"{key}: arXiv first author {found_author!r} vs bib {family!r}")
        print(f"checked {key}")
    for problem in problems:
        print("FAIL", problem)
    print(f"{len(bib)} references, {len(problems)} problems")
    return 1 if problems else 0


def self_test():
    bib = parse_bib('@article{one, title = {The {AI} Z{\\"u}ger--Test: A, B}, author = {van der Veen, Erik and Doe, J.},\n doi = {10.1/x}}\n'
                    '@misc{two, title = "Two", eprint = 2401.00001,}')
    assert bib["one"]["title"] == 'The {AI} Z{\\"u}ger--Test: A, B', bib
    assert bib["two"] == {"title": "Two", "eprint": "2401.00001"}, bib
    assert first_family(bib["one"]["author"]) == "van der Veen"
    assert first_family("Jane Q. Public and Doe, J.") == "Public"
    assert norm(bib["one"]["title"]) == norm("The AI Züger–Test: A, B") == "theaizugertestab"
    assert norm("<i>Ironies</i> of automation") == "ironiesofautomation"
    assert norm("J{\\o}sang") == norm("Jøsang") == norm("Josang") == "josang"
    print("self-test ok")
    return 0


if __name__ == "__main__":
    sys.exit(self_test() if "--self-test" in sys.argv else main())
