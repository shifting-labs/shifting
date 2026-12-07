# The research paper

LaTeX source of *Quiet by Default: When Should Coding Agents Interrupt
Developers?*, in ACM's `acmart` class (`sigconf`).

- `main.tex`: the paper.
- `references.bib`: every reference, each with a DOI or an arXiv ID.
- `figures/`: figures, drawn in TikZ.
- `scripts/check_refs.py`: checks each reference against Crossref and arXiv.
- `study/`: the study's tools, in Python ([study/README.md](study/README.md)).

## Build

With [Tectonic](https://tectonic-typesetting.github.io/), from this folder:

```bash
brew install tectonic
tectonic -X compile main.tex
```

The first build downloads the LaTeX packages the paper uses and caches them.
Any TeX Live install works too: `latexmk -pdf main.tex`.

arXiv does not run BibTeX, so its upload needs `main.bbl`, which
`tectonic -X compile --keep-intermediates main.tex` keeps.

## Check the references

```bash
python3 scripts/check_refs.py
```

It needs network access and fails when a DOI or arXiv ID does not resolve,
when a title or first author differs from its record, or when a citation and
the bibliography do not match. `--self-test` checks its parsing offline.
