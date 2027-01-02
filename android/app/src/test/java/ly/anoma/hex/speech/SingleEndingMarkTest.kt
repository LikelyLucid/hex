package ly.anoma.hex.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SingleEndingMarkTest {
    private fun format(raw: String, style: Style = Style.Polished, language: DictationLanguage = DictationLanguage.English,
                       single: Boolean = true) = SpokenText.format(raw,
        SpeechOptions(style, language, clean = false, translate = false, singleEndingMark = single))

    @Test fun runsOfTerminalDotsBecomeOneFullStop() {
        assertEquals("Hello.", format("Hello.."))
        assertEquals("Hello.", format("Hello..."))
        assertEquals("Hello.", format("Hello…"))
        assertEquals("Hello.", format("Hello...."))
        assertEquals("Hello.", format("Hello . . ."))
        assertEquals("Hello.", format("Hello.. ."))
    }

    @Test fun runsOfQuestionAndExclamationMarksBecomeOneMark() {
        assertEquals("Really?", format("Really??"))
        assertEquals("Really?", format("Really?!?"))
        assertEquals("Wow!", format("Wow!!"))
        assertEquals("Wow?", format("Wow!?!"))
        assertEquals("What?", format("What!?"))
        assertEquals("OK!", format("OK! !"))
    }

    @Test fun closingQuotesAndBracketsStayOutsideTheMark() {
        assertEquals("He said \"Hello.\"", format("He said \"Hello..\""))
        assertEquals("(Hello!)", format("(Hello!!)"))
    }

    @Test fun fullWidthMarksStayFullWidth() {
        assertEquals("你好。", format("你好。。", language = DictationLanguage.Chinese))
        assertEquals("你好！", format("你好！！", language = DictationLanguage.Chinese))
        assertEquals("你好？", format("你好？！", language = DictationLanguage.Chinese))
    }

    @Test fun textWithoutTerminalPunctuationIsNotGivenOneByThisLab() {
        assertEquals("hello", format("hello", Style.Casual))
        assertEquals("Hello", format("Hello", Style.Verbatim))
        assertEquals("Hello", SpokenText.singleEndingMark("Hello"))
    }

    @Test fun theLabAppliesToVerbatimToo() {
        assertEquals("Hello.", format("Hello...", Style.Verbatim))
        assertEquals("Wait?", format("Wait?!", Style.Verbatim))
    }

    @Test fun singleMarksAndInternalAbbreviationsAreUnchanged() {
        assertEquals("Hello.", format("Hello."))
        assertEquals("Wait?", format("Wait?"))
        assertEquals("I live in the U.S.", format("I live in the U.S."))
    }

    @Test fun theLabIsOffByDefault() {
        assertEquals("Hello..", format("Hello..", single = false))
        assertEquals("Wow!!", format("Wow!!", single = false))
    }
}
