"""Keep Atlas skills byte-identical across seat discovery directories."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CLAUDE = ROOT / ".claude" / "skills"
AGENTS = ROOT / ".agents" / "skills"
AGENTS_ONLY = {"atlas-craft"}


class AgentSkillsMirrorTest(unittest.TestCase):
    def test_skill_mirrors(self):
        names = {path.parent.name for path in CLAUDE.glob("*/SKILL.md")}
        names.update(path.name for path in AGENTS.glob("*") if path.is_dir())
        for name in sorted(names):
            source = CLAUDE / name / "SKILL.md"
            if name in AGENTS_ONLY and not source.exists():
                continue
            with self.subTest(skill=name):
                mirror = AGENTS / name / "SKILL.md"
                self.assertTrue(source.is_file(), f"Missing source for {name}")
                self.assertTrue(mirror.is_file(), f"Missing mirror for {name}")
                self.assertEqual(source.read_bytes(), mirror.read_bytes(), f"{name} differs")
