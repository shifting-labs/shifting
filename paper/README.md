# The research paper

LaTeX source of *Quiet by Default: When Should Coding Agents Interrupt
Developers?*, in ACM's `acmart` class (`sigconf`).

- `main.tex`: the paper.
- `references.bib`: every reference, each with a DOI or an arXiv ID.
- `figures/`: figures, drawn in TikZ, and the numbers they draw (`*.dat`), which
  `study/people.py` writes.
- `results/`: the results behind every number in the text and its tables, for the
  held-out half of the repositories and for the development half.
- `scripts/check_refs.py`: checks each reference against Crossref and arXiv.
- `scripts/check_numbers.py`: checks the text's and the tables' numbers against
  `results/`.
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
`tectonic -X compile --keep-intermediates main.tex` keeps. It also needs
`figures/` and `study/read-instructions.txt`, which the appendix prints.

## Check the references

```bash
python3 scripts/check_refs.py
```

It needs network access and fails when a DOI or arXiv ID does not resolve,
when a title or first author differs from its record, or when a citation and
the bibliography do not match. `--self-test` checks its parsing offline.

## Check the numbers

```bash
python3 scripts/check_numbers.py
```

It fills every table row, and every phrase that states one of our results, from
`results/`, and fails when `main.tex` does not hold one of them. Run it after the
results or the text change.
