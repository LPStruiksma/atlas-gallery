"""Offline unit tests for the NLS-2A Python port (no models, images or network).

Cases follow docs/visual-search/NLS_2A_RERANK_CONTRACT.md and the edge cases the
Kotlin SceneCountNegationRerankTest pins: parse table, missing vs observed zero,
flat head, negation contrast, deterministic ties, unchanged tail.
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nls2a as n  # noqa: E402
from nls2a import Candidate as C, Count, Semantics  # noqa: E402


class Parse(unittest.TestCase):
    def check(self, q, count, clause=None):
        s = n.parse(q)
        self.assertEqual((s.count, s.negated_clause), (count, clause), q)

    def test_contract_table(self):
        self.check("Two people on a beach", Count("exact", 2))
        self.check("Twee mensen op het strand", Count("exact", 2))
        self.check("A man and a woman", Count("exact", 2))
        self.check("Een man en een vrouw", Count("exact", 2))
        self.check("A single person", Count("exact", 1))
        self.check("Eén persoon", Count("exact", 1))
        self.check("eén persoon", Count("exact", 1))
        self.check("At least three people", Count("at_least", 3))
        self.check("Minstens drie mensen", Count("at_least", 3))
        self.check("A crowd", Count("crowd"))
        self.check("Een menigte", Count("crowd"))
        self.check("Church without people", Count("exact", 0), "people")
        self.check("Kerk zonder mensen", Count("exact", 0), "mensen")
        self.check("Beach without a dog", None, "a dog")
        self.check("Strand zonder rode jas", None, "rode jas")

    def test_other_animals_and_clothing_imply_no_people_count(self):
        self.check("Two dogs", None)
        self.check("A woman in a dress", Count("exact", 1))
        self.check("Iemand met een hoed op.", Count("exact", 1))
        self.check("A dress on a hanger", None)

    def test_decomposed_accent(self):
        self.check("Één persoon".replace("Één", "Eén"), Count("exact", 1))


class Rerank(unittest.TestCase):
    def head(self, n_items=10, **kw):
        return [C(f"id{i:02d}", 0.5 - i * 0.01, **kw) for i in range(n_items)]

    def test_no_cue_keeps_semantic_order(self):
        out = n.rerank(Semantics(), self.head())
        self.assertEqual([r.id for r in out], [f"id{i:02d}" for i in range(10)])

    def test_count_moves_exact_match_up_and_missing_is_neutral(self):
        cands = self.head()
        cands[3] = C("id03", cands[3].semantic, face_count=2)       # observed match
        cands[0] = C("id00", cands[0].semantic, person_count=0)     # observed zero: disagrees
        out = n.rerank(Semantics(Count("exact", 2)), cands)
        self.assertEqual(out[0].id, "id03")
        self.assertLess([r.id for r in out].index("id00"), len(out))
        scores = {r.id: r.score for r in out}
        self.assertEqual(scores["id05"], n.f32(cands[5].semantic))  # unknown: no bonus, no penalty
        self.assertLess(scores["id00"], n.f32(cands[0].semantic))   # -1 * sigma for off-by-two

    def test_max_of_faces_and_persons(self):
        cands = self.head()
        cands[2] = C("id02", cands[2].semantic, face_count=1, person_count=3)
        out = {r.id: r.score for r in n.rerank(Semantics(Count("exact", 3)), cands)}
        self.assertGreater(out["id02"], n.f32(cands[2].semantic))

    def test_flat_head_is_unchanged(self):
        cands = [C(f"id{i}", 0.25, face_count=i) for i in range(5)]
        out = n.rerank(Semantics(Count("exact", 2)), cands)
        self.assertEqual([r.id for r in out], sorted(c.id for c in cands))
        self.assertTrue(all(r.score == r.semantic for r in out))

    def test_negation_needs_two_usable_values_and_contrasts_within_head(self):
        cands = [C("a", 0.50, negated_clause_cosine=0.30), C("b", 0.49, negated_clause_cosine=0.05),
                 C("c", 0.48), C("d", 0.47)]
        out = n.rerank(Semantics(None, "a dog"), cands)
        self.assertEqual(out[0].id, "b")                            # lower dog cosine wins
        single = n.rerank(Semantics(None, "a dog"), [C("a", 0.5, negated_clause_cosine=0.3), C("b", 0.49)])
        self.assertEqual([r.id for r in single], ["a", "b"])        # one value: no evidence
        self.assertTrue(all(r.score == n.f32(r.semantic) for r in single))

    def test_out_of_range_negative_is_missing(self):
        cands = [C("a", 0.5, negated_clause_cosine=2.0), C("b", 0.49, negated_clause_cosine=0.1),
                 C("c", 0.48, negated_clause_cosine=0.2)]
        out = {r.id: r for r in n.rerank(Semantics(None, "x"), cands)}
        self.assertEqual(out["a"].score, n.f32(0.5))

    def test_tail_is_appended_unchanged_even_below_head_scores(self):
        cands = self.head(12)
        cands[1] = C("id01", cands[1].semantic, face_count=9)       # big mismatch pushes it down
        out = n.rerank(Semantics(Count("exact", 1)), cands, top_k=5)
        self.assertEqual([r.id for r in out[5:]], [f"id{i:02d}" for i in range(5, 12)])
        self.assertTrue(all(r.score == r.semantic for r in out[5:]))

    def test_ties_are_independent_of_input_order(self):
        a = [C("b", 0.4), C("a", 0.4), C("c", 0.3)]
        self.assertEqual([r.id for r in n.rerank(Semantics(Count("exact", 1)), a)],
                         [r.id for r in n.rerank(Semantics(Count("exact", 1)), list(reversed(a)))])

    def test_rejects_bad_input(self):
        with self.assertRaises(ValueError):
            n.rerank(Semantics(), [C("a", 0.1), C("a", 0.2)])
        with self.assertRaises(ValueError):
            n.rerank(Semantics(), [C(" ", 0.1)])
        with self.assertRaises(ValueError):
            n.rerank(Semantics(), [C("a", float("nan"))])
        with self.assertRaises(ValueError):
            n.rerank(Semantics(), self.head(), top_k=101)


if __name__ == "__main__":
    unittest.main()
