#!/usr/bin/env python3
"""Generate and check NLS-1 Gemma-tokenizer golden vectors."""

from __future__ import annotations

import argparse
import hashlib
import importlib
import json
from pathlib import Path
import sys
from typing import Any

EXPECTED_SHA256 = "6969e64047744a44bb3abfb5c50f8de0f7ed8b571d5444426ef931f651d1a0ef"
LENGTH = 64
HERE = Path(__file__).resolve().parent
DEFAULT_GOLDENS = HERE / "data" / "nls1_tokenizer_goldens.json"
NLS0_QUERIES_PATH = HERE / "data" / "nls0_queries.json"
MIN_GOLDEN_CASES = 200

BASE_CASES: tuple[tuple[str, str], ...] = (
    ("en_ascii_lower", "A Red Bicycle Beside The Canal"),
    ("nl_ascii_lower", "Een Rode Fiets Naast De Gracht"),
    ("en_unicode", "CAFÉ, naïve coöperation — déjà vu 👋"),
    ("nl_unicode", "IJsvogel bij de gracht: één foto, ’s avonds 🌷"),
    ("empty", ""),
    ("truncate_sticky_eos", " ".join(f"token{i:03d}" for i in range(160))),
)

EXTRA_CASES: tuple[tuple[str, str], ...] = (
    # Natural-language photo search: English (outfits, people, actions, scenes)
    ("en_outfit_yellow_coat", "woman wearing a bright yellow raincoat in the rain"),
    ("en_outfit_blue_suit", "man in a navy blue suit and red tie smiling"),
    ("en_outfit_floral_dress", "summer floral sundress with straw hat on a sunny day"),
    ("en_outfit_leather_jacket", "person in a black leather jacket riding a motorcycle"),
    ("en_outfit_striped_shirt", "child wearing a striped shirt and denim overalls"),
    ("en_outfit_winter_gear", "skier in an orange parka with goggles on snowy slope"),
    ("en_action_blowing_candles", "kid blowing out birthday candles on a chocolate cake"),
    ("en_action_playing_guitar", "musician playing an acoustic guitar around a campfire"),
    ("en_action_swimming_pool", "friends splashing in an outdoor swimming pool"),
    ("en_action_hiking_ridge", "hikers with backpacks climbing a rocky mountain trail"),
    ("en_action_pouring_coffee", "barista pouring latte art into a ceramic cup"),
    ("en_action_reading_hammock", "person reading a paperback book in a garden hammock"),
    ("en_scene_golden_hour", "golden hour sunset reflected in calm lake water"),
    ("en_scene_neon_alley", "wet cobblestone street reflecting neon signs at night"),
    ("en_scene_autumn_forest", "winding path covered in orange autumn leaves"),
    ("en_scene_farmers_market", "colorful crates of fresh tomatoes and herbs at market"),
    ("en_scene_cat_windowsill", "ginger cat sleeping curled up on a sunlit windowsill"),
    ("en_scene_train_window", "snowy pine trees seen through a train window"),
    ("en_scene_dinner_table", "candlelit dinner table with pasta salad and wine glasses"),
    ("en_scene_fireworks_harbor", "bright fireworks exploding over boats in the harbor"),
    # Natural-language photo search: Dutch (outfits, people, actions, scenes)
    ("nl_outfit_gele_regenjas", "vrouw in een felgele regenjas tijdens een bui"),
    ("nl_outfit_blauw_pak", "man in een donkerblauw pak met rode stropdas"),
    ("nl_outfit_bloemenjurk", "zomerjurk met bloemenprint en strohoed in de zon"),
    ("nl_outfit_leren_jas", "iemand met een zwarte leren jas op een motor"),
    ("nl_outfit_gestreept_shirt", "kind met een gestreept shirt en tuinbroek"),
    ("nl_outfit_wintersport", "skiër in een oranje jas met skibril op de piste"),
    ("nl_action_kaarsjes_uitblazen", "kind dat verjaardagskaarsjes uitblaast op een taart"),
    ("nl_action_gitaar_spelen", "muzikant die akoestische gitaar speelt bij een kampvuur"),
    ("nl_action_zwembad", "vrienden die spetteren in een buitenzwembad"),
    ("nl_action_bergwandeling", "wandelaars met rugzakken op een steil bergpad"),
    ("nl_action_koffie_schenken", "barista die melkschuim in een kopje koffie schenkt"),
    ("nl_action_hangmat_lezen", "iemand die een boek leest in een hangmat in de tuin"),
    ("nl_scene_zonsondergang_meer", "zonsondergang weerspiegeld in stil water van een meer"),
    ("nl_scene_gracht_avond", "verlichte bruggen langs een Amsterdamse gracht bij nacht"),
    ("nl_scene_herfstbos", "bospad vol oranje en gele herfstbladeren"),
    ("nl_scene_bloemenmarkt", "kleurrijke bossen tulpen en narcissen op de markt"),
    ("nl_scene_kat_vensterbank", "rode kat die slaapt op een zonnige vensterbank"),
    ("nl_scene_treinraam", "besneeuwde bomen gezien door het raam van een trein"),
    ("nl_scene_eettafel", "gezellig gedekte tafel met kaarsen en wijnglazen"),
    ("nl_scene_vuurwerk_haven", "vuurwerk boven de boten in de haven op oudjaarsavond"),
    # Accents, diacritics, non-ASCII scripts & NFC/NFD
    ("diacritic_nl_trema", "tweeënveertig reëel geïnteresseerd zeeëend"),
    ("diacritic_nl_acute", "één vóór café logé privé cliënt"),
    ("diacritic_nl_upper_non_ascii", "ÉÉN CAFÉ VOOR DE GRACHT — GEÏNTERESSEERD"),
    ("diacritic_fr_sentence", "L'été à Paris : crème brûlée, garçon, façade, œuvre"),
    ("diacritic_de_umlaut", "Große Straße in München: Überflüssige Äpfel & Öl"),
    ("diacritic_es_tilde", "¿Dónde está el niño? Mañana en España ¡Olé!"),
    ("diacritic_pt_cedilla", "São Paulo: coração, açúcar, avião e limões"),
    ("diacritic_nordic", "Århus, København, Malmö, Tromsø, Reykjavík, Þór"),
    ("diacritic_pl_cz", "Łódź, Kraków, żółć, Příliš žluťoučký kůň úpěl"),
    ("diacritic_tr_ro", "İstanbul, Şişli, güneş, București, țară, școală"),
    ("diacritic_nfd_combining", "cafe\u0301 nai\u0308ve re\u0301sume\u0301 e\u0301e\u0301n"),
    ("diacritic_nfc_vs_nfd", "é vs e\u0301 and ü vs u\u0308 and ñ vs n\u0303"),
    ("diacritic_greek", "Αθήνα ηλιοβασίλεμα θάλασσα καφές"),
    ("diacritic_cyrillic", "Москва зима снег фотография парк"),
    ("diacritic_vietnamese", "Phở bò Hà Nội buổi sáng trên phố cổ"),
    # Emoji & symbols (single, ZWJ, flags, skin tone, keycap, mixed)
    ("emoji_single_smile", "😊"),
    ("emoji_single_camera", "📸"),
    ("emoji_weather_row", "☀️🌤️⛅🌧️⛈️❄️🌈"),
    ("emoji_food_nl", "stroopwafel 🧇 kaas 🧀 koffie ☕ bier 🍺"),
    ("emoji_beach_en", "sunset at the beach 🌅🏖️🌊🐚"),
    ("emoji_animals", "dog 🐶 cat 🐱 bird 🐦 horse 🐴 duck 🦆"),
    ("emoji_zwj_family", "family portrait 👨‍👩‍👧‍👦 in the park"),
    ("emoji_zwj_profession", "astronaut 👩‍🚀 chef 👨‍🍳 firefighter 👩‍🚒"),
    ("emoji_flags_eu", "trip from 🇳🇱 to 🇧🇪 🇫🇷 🇩🇪 🇮🇹 🇪🇸"),
    ("emoji_skin_tones", "waving 👋👋🏻👋🏼👋🏽👋🏾👋🏿"),
    ("emoji_keycaps", "top 1️⃣ 2️⃣ 3️⃣ photos of 2026 #️⃣"),
    ("emoji_hearts_stars", "❤️🧡💛💚💙💜✨🌟💫"),
    ("emoji_melting_new", "hot summer day 🫠🥵🍦"),
    ("emoji_sports", "cycling 🚴‍♀️ running 🏃‍♂️ skiing ⛷️ swimming 🏊"),
    ("emoji_only_long", "🌷🌻🌼🌸🌺🌹💐🍀🍁🍂🌿🌱🌴🌵🌲🌳"),
    # Digits, dates, times, numbers, prices, coordinates
    ("num_iso_date", "2026-11-30"),
    ("num_dutch_date", "30-11-2026 om 14:35:09 uur"),
    ("num_us_date", "11/30/2026 at 2:35 PM"),
    ("num_year_range", "vacation photos from 1998-2026"),
    ("num_all_digits", "0123456789 9876543210"),
    ("num_zeros", "0 00 000 0000 00000"),
    ("num_currency_eur_usd", "receipt €12,50 + $99.95 = £88.00"),
    ("num_percent_temp", "battery 100% outside -4.5°C and +32.8°C"),
    ("num_gps_coords", "52.3676° N, 4.9041° E Amsterdam"),
    ("num_camera_exif", "f/1.8 1/250s ISO 800 35mm 4032x3024"),
    ("num_fractions_math", "1/2 + 3/4 = 1.25 (50% × 2.5 = 1¼)"),
    ("num_ordinal_en_nl", "1st 2nd 3rd 4th 1e 2e 3e 21ste"),
    ("num_large_grouped", "1,000,000 views and 2.500.000 pixels"),
    ("num_version_tag", "v2.14.0-rc.3 build #4096"),
    ("num_phone_format", "+31 (0)20 555-0199 ext. 42"),
    # Punctuation, quotes, brackets, operators, URLs, special/user-defined tokens
    ("punct_quotes_ascii", "he said 'hello' and \"goodbye\" quickly"),
    ("punct_quotes_curly", "‘single’ “double” „Dutch“ «French»"),
    ("punct_dashes_ellipsis", "wait—really? yes–no... maybe…"),
    ("punct_brackets", "(round) [square] {curly} <angle>"),
    ("punct_slashes_paths", "DCIM/Camera/IMG_20261130_120000.jpg C:\\Photos\\trip"),
    ("punct_symbols_row", "!@#$%^&*()_+-=[]{}|;:',.<>?/~`"),
    ("punct_hashtags", "#sunset #amsterdam #nofilter #street_photography"),
    ("punct_url_https", "https://example.org/photos/2026?tag=beach&sort=asc#top"),
    ("punct_email_like", "photo.archive+2026@example.nl"),
    ("punct_dutch_apostrophe", "'s morgens, 's middags, 's avonds, 't strand, z'n fiets"),
    ("punct_english_contractions", "can't won't I'm you're they've shouldn't've rock'n'roll"),
    ("punct_repeated_marks", "what?!?! really... yes!!! --- === ***"),
    ("punct_single_chars", ". , : ; ! ? - _ / \\"),
    ("special_control_literals", "<pad><eos><bos><unk>"),
    ("special_user_defined_tags", "<mask><start_of_turn>hello<end_of_turn>"),
    ("special_html_user_defined", "<table><tr><th>Item</th><td><b>Photo</b> <i>#1</i></td></tr></table>"),
    ("special_headings_code", "<h1>Album</h1><code>IMG_001</code><blockquote>note</blockquote>"),
    ("special_unused_and_bos", "<unused0> [@BOS@] <2mass> [toxicity=0] <start_of_image>"),
    # Mixed case & ASCII-only lowercasing
    ("case_all_upper_en", "RED CAR PARKED OUTSIDE THE MUSEUM"),
    ("case_all_upper_nl", "RODE AUTO GEPARKEERD VOOR HET MUSEUM"),
    ("case_camel_pascal", "camelCase PascalCase snake_case kebab-case SCREAMING_SNAKE"),
    ("case_mixed_brand", "iPhone 15 Pro Max vs Galaxy S24+ Ultra"),
    ("case_alternating", "AbCdEfGhIjKlMnOpQrStUvWxYz"),
    ("case_ascii_vs_unicode_upper", "ASCII LOWER vs ÄÖÜÉÈÊËÇÑØÅŁŽ"),
    ("case_dutch_ij", "IJsselmeer IJmuiden IJsland IJsvogel"),
    ("case_irish_scottish", "O'Connor McDonald's MacLeod d'Artagnan van der Berg"),
    ("case_acronyms", "HDR RAW JPEG PNG HEIC AVIF EXIF GPS"),
    ("case_single_upper_letters", "A B C D E F G H I J K L M N O P Q R S T U V W X Y Z"),
    # Whitespace runs, tabs, newlines, NBSP, ZWSP, literal metacharacter
    ("ws_single_space", " "),
    ("ws_two_spaces", "  "),
    ("ws_three_spaces", "   "),
    ("ws_leading_trailing", "   sunset over sea   "),
    ("ws_double_between_words", "red  bicycle  near  canal"),
    ("ws_mixed_runs", "a  b   c    d     e"),
    ("ws_31_spaces_prefix", (" " * 31) + "hello"),
    ("ws_32_spaces_prefix", (" " * 32) + "hello"),
    ("ws_33_spaces_prefix", (" " * 33) + "hello"),
    ("ws_single_tab", "\t"),
    ("ws_tabs_between_words", "alpha\tbeta\t\tgamma\t\t\tdelta"),
    ("ws_single_newline", "\n"),
    ("ws_newlines_runs", "line1\nline2\n\nline3\n\n\nline4"),
    ("ws_crlf", "first line\r\nsecond line\rthird"),
    ("ws_nbsp_and_thin", "100\u00a0km\u2009/\u2009h"),
    ("ws_zwsp_and_zwj", "word\u200bbreak and join\u200der"),
    ("ws_literal_metaspace", "hello\u2581world \u2581\u2581double"),
    ("ws_spaces_and_newlines", "  \n  \t  \n\n  "),
    # Very long inputs & boundary truncation (63 / 64 / >64 tokens)
    ("long_en_paragraph", (
        "A group of friends wearing colorful rain jackets walking across an old stone bridge "
        "in Amsterdam during a light autumn drizzle while bicycles pass by along the canal "
        "and warm yellow lights reflect in the dark water beneath the trees in the early evening "
        "after visiting a small museum and stopping for fresh pancakes and hot chocolate"
    )),
    ("long_nl_paragraph", (
        "Een groep vrienden in kleurrijke regenjassen die over een oude stenen brug in Amsterdam "
        "lopen tijdens een lichte herfstbui terwijl fietsers langs de gracht voorbijrijden en "
        "warme gele lichtjes weerspiegelen in het donkere water onder de bomen aan het begin van "
        "de avond na een bezoek aan een klein museum met pannenkoeken en warme chocolademelk"
    )),
    ("long_exact_63_digits", "0123456789" * 6 + "012"),
    ("long_exact_64_digits", "0123456789" * 6 + "0123"),
    ("long_exact_65_digits", "0123456789" * 6 + "01234"),
    ("long_repeated_word", " ".join(["canal"] * 80)),
    ("long_repeated_emoji", "🌷" * 80),
    ("long_byte_fallback_run", "𐐷" * 30),
    ("long_mixed_en_nl_dates", " ".join(f"foto {i} on 2026-11-{(i % 28) + 1:02d}" for i in range(40))),
    ("long_whitespace_and_words", ("   word   " * 40).strip()),
    # Byte-fallback & non-Latin scripts
    ("script_cjk_zh", "夕阳下的海滩和红色自行车"),
    ("script_japanese", "東京タワーの夜景と桜並木 2026年"),
    ("script_korean", "서울 한강 공원에서 자전거 타는 사람들"),
    ("script_arabic", "غروب الشمس على الشاطئ مع القوارب"),
    ("script_hebrew", "שקיעה בים עם חברים בחוף"),
    ("script_thai", "พระอาทิตย์ตกที่ชายหาดและเรือประมง"),
    ("script_devanagari", "समुद्र तट पर सूर्यास्त और दो लोग"),
    ("fallback_deseret_4byte", "rare 𐐷𐐸𐐹 bytes"),
    ("fallback_math_bold", "𝐀𝐁𝐂 𝕏 𝕳 123"),
    ("fallback_replacement_char", "broken \ufffd sequence"),
    ("fallback_control_bytes", "a\x00b\x01c\x07d\x1fe"),
    ("fallback_single_ascii_chars", "a b c x y z"),
)


def _load_nls0_cases() -> tuple[tuple[str, str], ...]:
    document = json.loads(NLS0_QUERIES_PATH.read_text(encoding="utf-8"))
    cases: list[tuple[str, str]] = []
    for query in document["queries"]:
        qid = query["id"]
        cases.append((f"nls0_{qid}_en", query["en"]))
        cases.append((f"nls0_{qid}_nl", query["nl"]))
    return tuple(cases)


CASES: tuple[tuple[str, str], ...] = BASE_CASES + _load_nls0_cases() + EXTRA_CASES


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sentencepiece_processor(model: Path) -> Any:
    module = importlib.import_module("sentencepiece")
    return module.SentencePieceProcessor(model_file=str(model))


def ascii_lower(text: str) -> str:
    """Match NLS-0 text_tower.ascii_lower / tf.strings.lower (ASCII only)."""
    return "".join(chr(ord(char) + 32) if "A" <= char <= "Z" else char for char in text)


def encode(processor: Any, text: str) -> tuple[list[int], dict[str, Any]]:
    normalized = ascii_lower(text)
    unpadded = list(processor.encode(normalized, out_type=int, add_bos=False, add_eos=False))
    eos_id, pad_id = processor.eos_id(), processor.pad_id()
    if eos_id < 0 or pad_id < 0:
        raise ValueError(f"tokenizer must define EOS and PAD IDs, got eos={eos_id}, pad={pad_id}")
    truncated = len(unpadded) + 1 > LENGTH
    token_ids = unpadded[: LENGTH - 1] + [eos_id]
    content_length = len(token_ids)
    token_ids.extend([pad_id] * (LENGTH - content_length))
    return token_ids, {
        "normalized_text": normalized,
        "content_length_including_eos": content_length,
        "truncated": truncated,
        "eos_is_sticky": token_ids[content_length - 1] == eos_id,
        "right_padding_only": all(value == pad_id for value in token_ids[content_length:]),
    }


def generate(model: Path) -> dict[str, Any]:
    actual_hash = sha256(model)
    if actual_hash != EXPECTED_SHA256:
        raise ValueError(f"tokenizer SHA-256 mismatch: expected {EXPECTED_SHA256}, got {actual_hash}")
    processor = sentencepiece_processor(model)
    cases = []
    for name, text in CASES:
        token_ids, semantics = encode(processor, text)
        cases.append({"name": name, "text": text, "token_ids": token_ids, **semantics})
    return {
        "schema_version": 1,
        "status": "verified",
        "contract": 'lower | tok(length=64, model="gemma", bos="no", eos="sticky")',
        "tokenizer": {
            "url": "https://storage.googleapis.com/big_vision/gemma_tokenizer.model",
            "sha256": actual_hash,
            "sentencepiece_version": importlib.import_module("sentencepiece").__version__,
            "bos_id": processor.bos_id(), "eos_id": processor.eos_id(), "pad_id": processor.pad_id(),
        },
        "cases": cases,
    }


def validate(document: dict[str, Any]) -> list[str]:
    errors: list[str] = []
    if document.get("status") != "verified":
        return ["goldens are BLOCKED, not verified"]
    tokenizer = document.get("tokenizer", {})
    if tokenizer.get("sha256") != EXPECTED_SHA256:
        errors.append("goldens name the wrong tokenizer SHA-256")
    eos_id, pad_id = tokenizer.get("eos_id"), tokenizer.get("pad_id")
    raw_cases = document.get("cases", [])
    case_names = [case.get("name") for case in raw_cases]
    if len(raw_cases) < MIN_GOLDEN_CASES:
        errors.append(f"expected at least {MIN_GOLDEN_CASES} golden cases, got {len(raw_cases)}")
    if len(case_names) != len(set(case_names)):
        errors.append("golden case set contains duplicate names")
    if set(case_names) != {name for name, _ in CASES}:
        errors.append("golden case set is incomplete or unexpected")
    for case in document.get("cases", []):
        ids = case.get("token_ids", [])
        length = case.get("content_length_including_eos", 0)
        if len(ids) != LENGTH:
            errors.append(f"{case.get('name')}: expected {LENGTH} IDs")
        elif not (1 <= length <= LENGTH):
            errors.append(f"{case.get('name')}: invalid content length")
        else:
            if ids[length - 1] != eos_id:
                errors.append(f"{case.get('name')}: EOS is not sticky")
            if any(value != pad_id for value in ids[length:]):
                errors.append(f"{case.get('name')}: padding is not exclusively on the right")
        if case.get("normalized_text") != ascii_lower(case.get("text", "")):
            errors.append(f"{case.get('name')}: lowercase normalization mismatch")
    return errors


def self_test() -> bool:
    """Offline contract regression tests; do not require tokenizer bytes or numpy."""
    from copy import deepcopy
    import unittest

    class StubProcessor:
        def __init__(self) -> None:
            self.seen: list[str] = []

        def eos_id(self) -> int:
            return 1

        def pad_id(self) -> int:
            return 0

        def encode(self, value: str, *, out_type: type, add_bos: bool, add_eos: bool) -> list[int]:
            if out_type is not int or add_bos or add_eos:
                raise ValueError("generator must use integer IDs without BOS or automatic EOS")
            self.seen.append(value)
            if value.startswith("token000 "):
                return list(range(2, LENGTH + 8))
            return [] if value == "" else [4, 5]

    class ContractTests(unittest.TestCase):
        def test_ascii_only_normalization(self) -> None:
            self.assertEqual(ascii_lower("Een KERK, ÉÉN Café"), "een kerk, ÉÉn café")
            self.assertEqual(ascii_lower("CAFÉ, IJsvogel 👋"), "cafÉ, ijsvogel 👋")

        def test_short_input_eos_and_right_padding(self) -> None:
            processor = StubProcessor()
            ids, semantics = encode(processor, "A Red Bicycle")
            self.assertEqual(processor.seen, ["a red bicycle"])
            self.assertEqual(ids[:4], [4, 5, 1, 0])
            self.assertEqual(len(ids), LENGTH)
            self.assertEqual(ids[3:], [0] * (LENGTH - 3))
            self.assertEqual(semantics["content_length_including_eos"], 3)
            self.assertFalse(semantics["truncated"])
            self.assertTrue(semantics["eos_is_sticky"])
            self.assertTrue(semantics["right_padding_only"])

        def test_unicode_parity_and_empty_query(self) -> None:
            processor = StubProcessor()
            unicode_ids, unicode_meta = encode(processor, "CAFÉ, ÉÉN Foto 👋")
            self.assertEqual(processor.seen, ["cafÉ, ÉÉn foto 👋"])
            self.assertEqual(unicode_ids[:3], [4, 5, 1])
            self.assertEqual(unicode_meta["normalized_text"], "cafÉ, ÉÉn foto 👋")
            ids, meta = encode(processor, "")
            self.assertEqual(ids, [1] + [0] * (LENGTH - 1))
            self.assertEqual(meta["content_length_including_eos"], 1)

        def test_long_query_keeps_eos_at_position_64(self) -> None:
            processor = StubProcessor()
            long_text = dict(CASES)["truncate_sticky_eos"]
            ids, meta = encode(processor, long_text)
            self.assertEqual(ids, list(range(2, LENGTH + 1)) + [1])
            self.assertEqual(len(ids), LENGTH)
            self.assertTrue(meta["truncated"])
            self.assertTrue(meta["eos_is_sticky"])
            self.assertEqual(meta["content_length_including_eos"], LENGTH)

        def test_validation_accepts_contract_and_rejects_corruption(self) -> None:
            processor = StubProcessor()
            cases = []
            for name, text in CASES:
                ids, meta = encode(processor, text)
                cases.append({"name": name, "text": text, "token_ids": ids, **meta})
            document = {
                "schema_version": 1,
                "status": "verified",
                "tokenizer": {"sha256": EXPECTED_SHA256, "eos_id": 1, "pad_id": 0},
                "cases": cases,
            }
            self.assertEqual(validate(document), [])
            self.assertIn("BLOCKED", validate({"status": "BLOCKED"})[0])

            bad = deepcopy(document)
            bad["cases"][2]["normalized_text"] = bad["cases"][2]["text"].lower()
            self.assertIn("lowercase normalization mismatch", " ".join(validate(bad)))
            bad = deepcopy(document)
            bad["cases"][0]["token_ids"][2] = 8
            self.assertIn("EOS is not sticky", " ".join(validate(bad)))
            bad = deepcopy(document)
            bad["cases"][0]["token_ids"][-1] = 8
            self.assertIn("padding is not exclusively on the right", " ".join(validate(bad)))
            bad = deepcopy(document)
            bad["tokenizer"]["sha256"] = "wrong"
            self.assertIn("wrong tokenizer SHA-256", " ".join(validate(bad)))
            bad = deepcopy(document)
            bad["cases"].pop()
            self.assertIn("case set is incomplete", " ".join(validate(bad)))

    suite = unittest.defaultTestLoader.loadTestsFromTestCase(ContractTests)
    return unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful()


def main() -> int:
    parser = argparse.ArgumentParser()
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--generate", action="store_true", help="write verified vectors")
    action.add_argument("--check", action="store_true", help="validate committed vectors")
    action.add_argument("--self-test", action="store_true", help="run offline mock-backed contract regression tests")
    parser.add_argument("--model", type=Path, help="external gemma_tokenizer.model")
    parser.add_argument("--output", type=Path, default=DEFAULT_GOLDENS)
    args = parser.parse_args()
    if args.self_test:
        return 0 if self_test() else 1
    if args.generate:
        if args.model is None:
            parser.error("--generate requires --model")
        args.output.write_text(json.dumps(generate(args.model), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"wrote {args.output}")
        return 0
    document = json.loads(args.output.read_text(encoding="utf-8"))
    errors = validate(document)
    if args.model is not None and not errors and generate(args.model) != document:
        errors.append("committed vectors differ from regeneration")
    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1
    print(f"verified {len(document['cases'])} cases in {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
