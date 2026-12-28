#!/usr/bin/env python3
"""NLS-5B query reader: prompt, output schema, validator and fallback (standard library only).

A local language model reads one EN/NL search request and returns a small facet object:

  scene          English visual phrase for what the photo shows, without the negated thing
  count_kind     none | exact | at_least | crowd     (+ count_value)
  negated        English phrase for what the user excluded, or null
  negation_span  the words in the ORIGINAL request that express the exclusion, or null
  clothing       zero or more items from a closed vocabulary
  place, action  short free phrases or null

Everything the model says is untrusted until `validate` accepts it. Anything that fails
falls back to the original request, and the deterministic rule reader (nls2a.parse)
decides count and negation, exactly as without a reader. The validator only drops a facet
on positive evidence it is wrong (not in the vocabulary, a negation with no cue in the
request, a span that is not in the request); the reason is recorded, never swallowed.
"""
import json
import re
import unicodedata

CLOTHING = [
    "dress", "wedding dress", "skirt", "shorts", "jeans", "trousers", "shirt", "sweater", "hoodie",
    "jacket", "coat", "suit", "tuxedo", "tie", "uniform", "swimsuit", "swim trunks", "scarf", "hat",
    "cap", "helmet", "glasses", "sunglasses", "gloves", "boots", "shoes", "sandals", "bag",
    "backpack", "mask", "costume",
]
COUNT_KINDS = ["none", "exact", "at_least", "crowd"]
# Cues that let a request carry a negation at all (EN and NL). A negation facet without one is invented.
NEGATION_CUE = re.compile(r"\b(?:without|with no|no|not|none|zonder|geen|niet|nooit|maar niet)\b|\bn(?:ie)?t\b",
                          re.IGNORECASE)

SCHEMA = {
    "type": "object",
    "properties": {
        "scene": {"type": "string", "maxLength": 140},
        "count_kind": {"enum": COUNT_KINDS},
        "count_value": {"type": "integer", "minimum": 0, "maximum": 4},
        "negated": {"type": ["string", "null"], "maxLength": 40},
        "negation_span": {"type": ["string", "null"], "maxLength": 60},
        "clothing": {"type": "array", "items": {"enum": CLOTHING}, "maxItems": 4},
        "place": {"type": ["string", "null"], "maxLength": 40},
        "action": {"type": ["string", "null"], "maxLength": 40},
    },
    "required": ["scene", "count_kind", "count_value", "negated", "negation_span", "clothing", "place", "action"],
}

INSTRUCTIONS = (
    "You read one photo-library search request, written in English or Dutch, and describe it as one JSON object.\n"
    "Fields: scene = an English phrase for what the photo shows (positive content only; if the user excludes "
    "something, leave it out of the scene); count_kind/count_value = how many people are asked for (none = not "
    "stated, exact N, at_least N, crowd; \"without people\" is exact 0); negated = the English phrase for what the "
    "user excludes, else null; negation_span = the words copied from the request that express the exclusion, "
    "else null; clothing = garments and accessories the request names, chosen only from the allowed list; "
    "place and action = short English phrases or null.\n"
    f"Allowed clothing: {', '.join(CLOTHING)}.\n"
    "Never add anything the request does not say. Do not guess colours or details.\n\n"
)


def build_prompt(shots, query):
    p = INSTRUCTIONS
    for s in shots:
        p += f"Request: {s['text']}\nJSON: {json.dumps(s['reading'], ensure_ascii=False)}\n\n"
    return p + f"Request: {query}\nJSON: "


def reading_from_gold(g, scene):
    """Few-shot answer from a hand-written gold entry plus its scene phrase."""
    kind, value = g["count"]
    return {"scene": scene, "count_kind": kind, "count_value": value, "negated": g["negated"],
            "negation_span": None, "clothing": g["clothing"], "place": g["place"], "action": g["action"]}


def _norm(s):
    return unicodedata.normalize("NFC", s).casefold().strip()


def validate(query, raw):
    """Validate one raw model output against the request.

    Returns (reading, notes). `reading` is None when the output is unusable as a whole (the
    caller then uses the original request and the rule reader); otherwise it is a dict with
    the accepted facets, where a facet the validator dropped is None / [] and named in `notes`.
    """
    notes = []
    try:
        d = json.loads(raw) if isinstance(raw, str) else raw
    except (TypeError, ValueError) as e:
        return None, [f"invalid_json: {e}"]
    if not isinstance(d, dict):
        return None, ["not_an_object"]
    scene = d.get("scene")
    if not isinstance(scene, str) or not scene.strip():
        return None, ["empty_scene"]
    scene = " ".join(scene.split())
    if len(scene.split()) > 24:
        return None, ["scene_too_long"]
    kind, value = d.get("count_kind"), d.get("count_value")
    if kind not in COUNT_KINDS or not isinstance(value, int) or isinstance(value, bool):
        return None, ["bad_count"]
    if (kind == "exact" and not 0 <= value <= 4) or (kind == "at_least" and not 1 <= value <= 4):
        notes.append(f"count_out_of_range:{kind}/{value}")
        kind, value = "none", 0
    if kind in ("none", "crowd") and value != 0:
        value = 0
    q = _norm(query)
    negated, span = d.get("negated"), d.get("negation_span")
    if negated is not None or span is not None:
        if not (isinstance(negated, str) and isinstance(span, str) and negated.strip() and span.strip()):
            notes.append("negation_incomplete")
            negated = span = None
        elif _norm(span) not in q:
            notes.append(f"negation_span_not_in_request:{span!r}")
            negated = span = None
        elif not NEGATION_CUE.search(q):
            notes.append("negation_without_cue")
            negated = span = None
        elif len(negated.split()) > 4:
            notes.append("negated_too_long")
            negated = span = None
        else:
            negated = " ".join(negated.split()).casefold()
            if negated in _norm(scene):
                # the scene still names the excluded thing: it would retrieve exactly that
                notes.append("scene_names_negated")
                return None, notes
    cloth = d.get("clothing")
    if not isinstance(cloth, list) or any(c not in CLOTHING for c in cloth):
        notes.append("clothing_outside_vocabulary")
        cloth = []
    out = {"scene": scene, "count_kind": kind, "count_value": value, "negated": negated,
           "negation_span": span, "clothing": sorted(set(cloth)),
           "place": _short(d.get("place")), "action": _short(d.get("action"))}
    return out, notes


def _short(v):
    return " ".join(v.split()).casefold() if isinstance(v, str) and v.strip() and len(v.split()) <= 6 else None


def to_rule_count(reading):
    """Reader count facet -> the (kind, value) tuple nls2a.Count uses, or None when not stated."""
    k = reading["count_kind"]
    if k == "none":
        return None
    return (k, reading["count_value"])


# ---------------------------------------------------------------- fidelity against hand-written gold

def fidelity(reading, gold):
    """Per-field agreement of one validated reading with its gold entry (None reading = fallback)."""
    if reading is None:
        return {"valid": False}
    gk, gv = gold["count"]
    return {
        "valid": True,
        "count": (reading["count_kind"], reading["count_value"]) == (gk, gv),
        "negation_presence": (reading["negated"] is not None) == (gold["negated"] is not None),
        "negation_phrase": (None if gold["negated"] is None
                            else reading["negated"] is not None and gold["negated"] in reading["negated"]),
        "clothing_exact": reading["clothing"] == gold["clothing"],
        "clothing_hits": len(set(reading["clothing"]) & set(gold["clothing"])),
        "clothing_pred": len(reading["clothing"]), "clothing_gold": len(gold["clothing"]),
    }
