import unittest

from mu_search import matching
from mu_search.normalize import fold, normalize


class FoldTest(unittest.TestCase):
    def test_accents_and_case(self):
        self.assertEqual(fold("Ebène"), "ebene")
        self.assertEqual(fold("ÉBÈNE"), "ebene")
        self.assertEqual(fold("Rivière-du-Rempart"), "riviere du rempart")
        self.assertEqual(fold("Aéroport de Plaisance"), "aeroport de plaisance")

    def test_ligatures_and_apostrophes(self):
        self.assertEqual(fold("Crève Cœur"), "creve coeur")
        self.assertEqual(fold("Cybercité d'Ebène"), "cybercite d ebene")
        self.assertEqual(fold("Côte d’Or"), "cote d or")

    def test_empty(self):
        self.assertEqual(fold(None), "")
        self.assertEqual(fold("  -- "), "")

    def test_abbreviations(self):
        self.assertEqual(normalize("St Pierre"), normalize("Saint-Pierre"))
        self.assertEqual(normalize("Ste Croix"), "sainte croix")
        self.assertEqual(normalize("Mt Ory"), "mont ory")


class ScoreTest(unittest.TestCase):
    def test_levels(self):
        self.assertEqual(matching.score("caudan", "Caudan"), matching.EXACT)
        self.assertEqual(matching.score("caud", "Caudan Waterfront"), matching.PREFIX)
        self.assertEqual(matching.score("phoenix jum", "Jumbo Phoenix"), matching.WORD_PREFIX)
        self.assertEqual(matching.score("agatelle", "Bagatelle"), matching.SUBSTRING)
        self.assertEqual(matching.score("xyz", "Bagatelle"), matching.NONE)

    def test_accent_insensitive(self):
        self.assertEqual(matching.score("ebene", "Ebène"), matching.EXACT)
        self.assertEqual(matching.score("riviere du rempart", "Rivière du Rempart"), matching.EXACT)
        self.assertEqual(matching.score("aeroport", "Aéroport de Plaisance"), matching.PREFIX)

    def test_short_substring_ignored(self):
        self.assertEqual(matching.score("ag", "Bagatelle"), matching.NONE)

    def test_each_name_word_used_once(self):
        self.assertEqual(matching.score("port port", "Port Louis"), matching.NONE)


if __name__ == "__main__":
    unittest.main()
