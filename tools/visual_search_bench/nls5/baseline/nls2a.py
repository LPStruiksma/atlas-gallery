#!/usr/bin/env python3
"""NLS-5A: host-side Python port of the NLS-2A rerank contract.

Mirrors app/.../featurevisual/nls/rerank/SceneCountNegationRerank.kt (parse and
rerank) at the contract in docs/visual-search/NLS_2A_RERANK_CONTRACT.md, so the
shared baseline can be scored with the exact NLS-2A formula and not with the
NLS-0 benchmark heuristic. numpy-free on purpose: the unit tests run anywhere.

Differences from the Kotlin that cannot change a result: Python's re is Unicode
aware by default (Kotlin needs (?U)); cosines are rounded through float32 like
Kotlin's Float before they are compared.
"""
import math
import re
import struct
import unicodedata
from dataclasses import dataclass
from typing import Optional

TOP_K = 100
COUNT_WEIGHT = 1.0
NEGATION_WEIGHT = 1.0
MIN_DISPERSION = 1e-6

_L = r"[^\W\d_]"                     # a letter
_NEG_BODY = r"(?:[^\W_]|[̀-ͯ\s-])+?"  # letters, digits, marks, whitespace, '-'

_stressed_one = re.compile(r"\b(?:eén|éen)\b")
_negative = re.compile(
    r"\b(?:without|with no|no|zonder|geen)\s+(" + _NEG_BODY + r")"
    r"(?=\s+(?:in|on|at|op|bij|met|while|maar|die|dat)\b|[,.!?;:]|$)")
_generic_people = re.compile(r"^(?:(?:any|enige)\s+)?(?:people|persons|mensen|personen)$")
_empty_scene = re.compile(
    r"\b(?:empty|deserted|leeg|lege)\s+(?:beach|church|street|room|strand|kerk|straat|kamer)\b")
_quantity = re.compile(
    r"\b(?:(at least|ten minste|minstens)\s+)?(one|two|three|four|1|2|3|4|een|één|twee|drie|vier)\s+"
    r"(?:" + _L + r"+\s+){0,2}"
    r"(?:people|persons|person|men|man|women|woman|mensen|personen|persoon|mannen|man|vrouwen|vrouw)\b")
_singleton = re.compile(
    r"\b(?:a single|single|an|a|een enkele|één|een)\s+(?:person|persoon|man|woman|vrouw|bride|bruid)\b")
_individual = re.compile(
    r"\b(?:a|an|een|één)\s+(?:(?:young|old|jonge|oude)\s+)?(?:man|woman|person|persoon|vrouw|bride|bruid)\b")
_crowd = re.compile(r"\b(?:crowd|crowded|menigte|mensenmassa)\b")
_single_actor = re.compile(r"\b(?:someone|somebody|iemand)\b")
_couple = re.compile(r"\b(?:a couple|een stel)\b")
_NUMBERS = {"one": 1, "1": 1, "een": 1, "één": 1, "two": 2, "2": 2, "twee": 2,
            "three": 3, "3": 3, "drie": 3, "four": 4, "4": 4, "vier": 4}


@dataclass(frozen=True)
class Count:
    kind: str            # "exact" | "at_least" | "crowd"
    value: int = 0


@dataclass(frozen=True)
class Semantics:
    count: Optional[Count] = None
    negated_clause: Optional[str] = None


@dataclass(frozen=True)
class Candidate:
    id: str
    semantic: float
    face_count: Optional[int] = None
    person_count: Optional[int] = None
    negated_clause_cosine: Optional[float] = None


@dataclass(frozen=True)
class Ranked:
    id: str
    semantic: float
    score: float


def f32(x):
    return struct.unpack("f", struct.pack("f", x))[0]


def parse(query):
    text = unicodedata.normalize("NFC", query).lower().strip()
    text = _stressed_one.sub("één", text)
    m = _negative.search(text)
    clause = m.group(1).strip() if m and m.group(1).strip() else None
    if clause is not None and _generic_people.match(clause):
        count = Count("exact", 0)
    elif _empty_scene.search(text):
        count = Count("exact", 0)
    else:
        number = _quantity.search(text)
        paired = len(_individual.findall(text)) >= 2
        if number and (_NUMBERS[number.group(2)] > 1 or not paired):
            v = _NUMBERS[number.group(2)]
            count = Count("at_least" if number.group(1) else "exact", v)
        elif _couple.search(text):
            count = Count("exact", 2)
        elif paired:
            count = Count("exact", 2)
        elif _singleton.search(text) or _individual.search(text) or _single_actor.search(text):
            count = Count("exact", 1)
        elif _crowd.search(text):
            count = Count("crowd")
        else:
            count = None
    return Semantics(count, clause)


def _agreement(want, seen):
    if want.kind == "exact":
        return 1.0 if seen == want.value else -min(abs(seen - want.value), 2) / 2.0
    if want.kind == "at_least":
        return 1.0 if seen >= want.value else -min(want.value - seen, 2) / 2.0
    return 1.0 if seen >= 5 else (-0.5 if seen <= 2 else 0.0)


def _observed_people(c):
    faces = c.face_count if c.face_count is not None and c.face_count >= 0 else None
    persons = c.person_count if c.person_count is not None and c.person_count >= 0 else None
    return None if faces is None and persons is None else max(faces or 0, persons or 0)


def _usable_negative(v):
    return float(v) if v is not None and math.isfinite(v) and -1.0 <= v <= 1.0 else None


def rerank(semantics, candidates, top_k=TOP_K):
    if not 0 <= top_k <= TOP_K:
        raise ValueError("Only the semantic top 100 can be reranked")
    seen_ids = set()
    for c in candidates:
        if not c.id.strip() or not math.isfinite(c.semantic) or c.id in seen_ids:
            raise ValueError("Each candidate needs a unique, nonblank ID and finite cosine")
        seen_ids.add(c.id)
    ordered = sorted(candidates, key=lambda c: (-f32(c.semantic), c.id))

    def original():
        return [Ranked(c.id, c.semantic, c.semantic) for c in ordered]

    if top_k == 0 or len(candidates) < 2 or (
            semantics.count is None and not (semantics.negated_clause or "").strip()):
        return original()
    head = ordered[:top_k]
    if len(head) < 2:
        return original()
    sem = [f32(c.semantic) for c in head]
    mean = sum(sem) / len(sem)
    dispersion = math.sqrt(sum((s - mean) ** 2 for s in sem) / len(sem))
    if not math.isfinite(dispersion) or dispersion <= MIN_DISPERSION:
        return original()
    negs = []
    if (semantics.negated_clause or "").strip():
        negs = [v for v in (_usable_negative(c.negated_clause_cosine) for c in head) if v is not None]
    neg_mean = sum(negs) / len(negs) if negs else 0.0
    neg_std = math.sqrt(sum((v - neg_mean) ** 2 for v in negs) / len(negs)) if len(negs) >= 2 else 0.0
    use_negative = neg_std > MIN_DISPERSION and math.isfinite(neg_std)
    rows = []
    for c, s in zip(head, sem):
        adj = 0.0
        seen = _observed_people(c)
        if semantics.count is not None and seen is not None:
            adj += COUNT_WEIGHT * _agreement(semantics.count, seen)
        neg = _usable_negative(c.negated_clause_cosine)
        if use_negative and neg is not None:
            adj -= NEGATION_WEIGHT * max(-1.0, min(1.0, (neg - neg_mean) / neg_std))
        rows.append(Ranked(c.id, c.semantic, f32(s + dispersion * adj)))
    rows.sort(key=lambda r: (-r.score, -f32(r.semantic), r.id))
    return rows + [Ranked(c.id, c.semantic, c.semantic) for c in ordered[len(head):]]
