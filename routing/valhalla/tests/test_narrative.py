from mu_routing.narrative import fix_french_text, localize


def test_feminine_ordinals_before_sortie():
    assert fix_french_text("prenez la 1er sortie") == "prenez la 1re sortie"
    assert fix_french_text("prenez la 2e sortie") == "prenez la 2e sortie"
    assert fix_french_text("prenez la 3ème sortie") == "prenez la 3e sortie"
    assert fix_french_text("prenez la 10ème sortie") == "prenez la 10e sortie"


def test_street_names_untouched():
    assert fix_french_text("Tournez à gauche dans Rue du 1er Mai.") == "Tournez à gauche dans Rue du 1er Mai."


def test_localize_only_for_french():
    resp = {"a": ["prenez la 1er sortie"], "n": 3}
    assert localize(resp, "en-GB") is resp
    assert localize(resp, "fr-FR") == {"a": ["prenez la 1re sortie"], "n": 3}
