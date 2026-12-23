package dev.pfongkye.ideas.pdf.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationCleanerTest {
    private fun clean(raw: String, lang: String? = null) = DictationCleaner.clean(raw, lang)

    // Fillers and spaces

    @Test fun stripsFrenchFillers() {
        assertEquals("Dupont", clean("euh Dupont"))
        assertEquals("Jean Dupont", clean("Euh, Jean Dupont"))
        assertEquals("Jean Dupont", clean("Jean euh Dupont"))
        assertEquals("Jean Dupont", clean("Jean Dupont euh"))
        assertEquals("Jean Dupont", clean("heu... Jean Dupont"))
        assertEquals("Jean Dupont", clean("hum hum Jean Dupont"))
        assertEquals("Jean Dupont", clean("euhhh Jean euhh Dupont"))
        assertEquals("Marseille", clean("ben Marseille"))
        assertEquals("Marseille", clean("bah, Marseille"))
        assertEquals("Marseille", clean("beh Marseille"))
    }

    @Test fun stripsEnglishFillers() {
        assertEquals("John Smith", clean("um John Smith"))
        assertEquals("John Smith", clean("Uh, John Smith"))
        assertEquals("John, Smith", clean("John, uh, Smith"))
        assertEquals("John Smith", clean("John umm Smith"))
        assertEquals("John Smith", clean("erm John Smith"))
        assertEquals("John Smith", clean("John Smith er"))
        assertEquals("John Smith", clean("hmm, John Smith"))
    }

    @Test fun keepsWordsThatContainAFiller() {
        assertEquals("Humbert Bernard", clean("Humbert Bernard"))
        assertEquals("Benoit Berger", clean("Benoit Berger"))
        assertEquals("Ben Martin", clean("Ben Martin"))
        assertEquals("Umberto Eco", clean("Umberto Eco"))
        assertEquals("Hermès", clean("Hermès"))
        assertEquals("l'ermite", clean("l'ermite"))
    }

    @Test fun capitalLeadingBenIsOnlyAFillerBeforeAComma() {
        assertEquals("Marseille", clean("Ben, Marseille"))
        assertEquals("Ben Dupont", clean("Ben Dupont"))
    }

    @Test fun collapsesAndTrimsSpaces() {
        assertEquals("12 rue des Lilas", clean("   12   rue  des\tLilas \n"))
        assertEquals("a, b", clean("a ,  b"))
        assertEquals("", clean("   "))
        assertEquals("", clean("euh"))
        assertEquals("", clean("euh, hum..."))
    }

    @Test fun capitalisesWhenALeadingFillerWasRemoved() {
        assertEquals("Je m'appelle Jean", clean("Euh je m'appelle Jean"))
        assertEquals("je m'appelle Jean", clean("je m'appelle Jean"))
    }

    @Test fun dropsASingleClosingFullStop() {
        assertEquals("Dupont", clean("Dupont."))
        assertEquals("12 rue des Lilas", clean("12 rue des Lilas."))
        assertEquals("Il fait beau. Merci", clean("Il fait beau. Merci"))
        assertEquals("Il fait beau. Merci.", clean("Il fait beau. Merci."))
        assertEquals("Vraiment ?", clean("Vraiment ?"))
        assertEquals("Et puis...", clean("Et puis..."))
    }

    @Test fun withoutNormalisationDigitsStayWords() {
        assertEquals("vingt-deux", DictationCleaner.clean("euh vingt-deux", normalise = false))
    }

    // French numbers

    @Test fun frenchNumbers() {
        val cases = mapOf(
            "vingt-deux" to "22", "vingt deux" to "22", "vingt et un" to "21", "trente et un" to "31", "quarante-cinq" to "45",
            "soixante-neuf" to "69", "soixante et onze" to "71", "soixante-douze" to "72", "soixante-dix-sept" to "77",
            "quatre-vingts" to "80", "quatre-vingt-un" to "81", "quatre-vingt-dix" to "90", "quatre-vingt-dix-sept" to "97",
            "quatre vingt quinze" to "95", "septante" to "70", "nonante-neuf" to "99", "huitante-deux" to "82",
            "cent" to "100", "cent un" to "101", "deux cents" to "200", "trois cent quarante-deux" to "342",
            "mille" to "1000", "deux mille" to "2000", "mille neuf cent quatre-vingt-dix-neuf" to "1999",
            "dix-neuf cent quatre-vingts" to "1980", "deux mille quinze" to "2015", "vingt mille" to "20000",
            "cent mille" to "100000", "un million deux cent mille" to "1200000", "douze" to "12", "seize" to "16",
        )
        for ((spoken, digits) in cases) assertEquals(spoken, digits, clean(spoken))
    }

    @Test fun frenchNumbersInASentence() {
        assertEquals("J'ai 25 ans", clean("J'ai vingt-cinq ans"))
        assertEquals("Il habite au 12 rue Pasteur", clean("Il habite au douze rue Pasteur"))
        assertEquals("100 pour 100", clean("cent pour cent"))
    }

    @Test fun smallNumbersStayWordsInASentenceButNotAlone() {
        assertEquals("j'ai trois enfants", clean("j'ai trois enfants"))
        assertEquals("3", clean("trois"))
        assertEquals("0", clean("zéro"))
        assertEquals("1", clean("un"))
        assertEquals("deux trois", clean("deux trois"))
    }

    @Test fun twoNumbersThatDoNotMergeStaySeparate() {
        assertEquals("12 34", clean("douze trente-quatre"))
        assertEquals("deux quatre", clean("deux quatre"))
    }

    // English numbers

    @Test fun englishNumbers() {
        val cases = mapOf(
            "twenty two" to "22", "twenty-two" to "22", "ninety nine" to "99", "thirteen" to "13", "forty" to "40",
            "one hundred" to "100", "one hundred and five" to "105", "two hundred forty three" to "243",
            "one thousand" to "1000", "two thousand and five" to "2005", "two thousand fifteen" to "2015",
            "twenty one thousand" to "21000", "three million" to "3000000", "nineteen hundred" to "1900",
        )
        for ((spoken, digits) in cases) assertEquals(spoken, digits, clean(spoken, "en"))
    }

    @Test fun englishSmallNumbersStayWordsInASentence() {
        assertEquals("I have three kids", clean("I have three kids", "en"))
        assertEquals("I am 42 years old", clean("I am forty-two years old", "en"))
        assertEquals("no one", clean("no one", "en"))
    }

    // Dates

    @Test fun frenchDates() {
        assertEquals("03/03/2015", clean("trois mars deux mille quinze"))
        assertEquals("01/01/2020", clean("le premier janvier 2020"))
        assertEquals("01/01/2020", clean("le premier janvier deux mille vingt"))
        assertEquals("14/07/1789", clean("le quatorze juillet mille sept cent quatre-vingt-neuf"))
        assertEquals("22/11/1985", clean("vingt-deux novembre mille neuf cent quatre-vingt-cinq"))
        assertEquals("05/02/2001", clean("5 février 2001"))
        assertEquals("05/02/2001", clean("le 5 février 2001"))
        assertEquals("31/12/1999", clean("trente et un décembre dix-neuf cent quatre-vingt-dix-neuf"))
        assertEquals("15/08/2024", clean("quinze août deux mille vingt-quatre"))
        assertEquals("01/03/2015", clean("1er mars 2015"))
        assertEquals("21/06/1990", clean("vingt et un juin 1990"))
        assertEquals("29/02/2024", clean("vingt-neuf février 2024"))
        assertEquals("01/09/2010", clean("premier septembre deux mille dix"))
        assertEquals("10/10/2010", clean("10 octobre 2010"))
    }

    @Test fun frenchDateInASentenceKeepsItsWords() {
        assertEquals("Né le 03/03/2015 à Lyon", clean("Né le trois mars deux mille quinze à Lyon"))
    }

    @Test fun englishDates() {
        assertEquals("03/03/2015", clean("March third twenty fifteen", "en"))
        assertEquals("03/03/2015", clean("March 3rd, 2015", "en"))
        assertEquals("03/03/2015", clean("March 3 2015", "en"))
        assertEquals("03/03/2015", clean("the third of March two thousand fifteen", "en"))
        assertEquals("03/03/2015", clean("3 March 2015", "en"))
        assertEquals("23/07/1999", clean("July twenty-third nineteen ninety nine", "en"))
        assertEquals("23/07/1999", clean("July twenty third nineteen ninety-nine", "en"))
        assertEquals("05/05/2005", clean("May fifth two thousand and five", "en"))
        assertEquals("05/05/2005", clean("May fifth twenty oh five", "en"))
        assertEquals("01/01/2020", clean("January first twenty twenty", "en"))
        assertEquals("31/10/2024", clean("October thirty first 2024", "en"))
        assertEquals("12/12/2012", clean("the twelfth of December twenty twelve", "en"))
    }

    @Test fun anAmbiguousEnglishDateIsWrittenDayFirst() {
        assertEquals("04/05/2020", clean("May fourth 2020", "en"))
        assertEquals("05/04/2020", clean("April fifth 2020", "en"))
    }

    @Test fun datesThatAreNotCompleteOrNotRealStayAsSpoken() {
        assertEquals("trois mars", clean("trois mars"))
        assertEquals("March third", clean("March third", "en"))
        assertEquals("31 février 2020", clean("31 février 2020"))
        assertEquals("31 février 2020", clean("trente et un février 2020"))
        assertEquals("30 February 2021", clean("30 February 2021", "en"))
    }

    @Test fun aDateKeepsItsLeadingWordWhenItIsNotAlone() {
        assertEquals("Fait le 03/03/2015 à Paris", clean("Fait le 3 mars 2015 à Paris"))
    }

    // Phone numbers

    @Test fun frenchPhoneNumbers() {
        assertEquals(
            "06 12 34 56 78",
            clean("zéro six douze trente-quatre cinquante-six soixante-dix-huit"),
        )
        assertEquals("06 12 34 56 78 90", clean("zéro six douze trente-quatre cinquante-six soixante-dix-huit quatre-vingt-dix"))
        assertEquals("01 23 45 67 89", clean("zéro un vingt-trois quarante-cinq soixante-sept quatre-vingt-neuf"))
        assertEquals("06 12 34 56 78", clean("zéro six un deux trois quatre cinq six sept huit"))
        assertEquals("07 80 00 00 00", clean("zéro sept quatre-vingts zéro zéro zéro zéro zéro zéro"))
    }

    @Test fun englishPhoneNumbers() {
        assertEquals("0791234567", clean("zero seven nine one two three four five six seven", "en"))
    }

    @Test fun aShortZeroRunIsNotAPhoneNumber() {
        assertEquals("0", clean("zéro"))
        assertEquals("zéro six", clean("zéro six"))
    }

    @Test fun aPhoneNumberInASentence() {
        assertEquals(
            "Mon numéro est 06 12 34 56 78 merci",
            clean("Mon numéro est zéro six douze trente-quatre cinquante-six soixante-dix-huit merci"),
        )
    }

    // Combination

    @Test fun fillersAndNumbersTogether() {
        assertEquals("22", clean("euh vingt euh deux"))
        assertEquals("03/03/2015", clean("Euh, le trois mars, euh, deux mille quinze."))
        assertEquals("Marseille", clean("Euh... Marseille."))
    }

    @Test fun textWithoutNumbersIsUntouched() {
        assertEquals("rue de la République", clean("rue de la République"))
        assertEquals("Élodie Martin-Lefèvre", clean("Élodie Martin-Lefèvre"))
        assertEquals("a@b.fr", clean("a@b.fr"))
        assertEquals("12/03/2015", clean("12/03/2015"))
    }
}
