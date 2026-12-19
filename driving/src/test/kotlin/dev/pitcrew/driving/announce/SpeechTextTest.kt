package dev.pitcrew.driving.announce

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    private fun say(text: String, sender: String? = null) = SpeechText.clean(text, sender).text
    private fun sent(text: String) = SpeechText.clean(text).sent

    // ---- links

    @Test
    fun aLinkBecomesALinkToItsDomain() {
        assertEquals("watch this a link to youtube.com now", say("watch this https://www.youtube.com/watch?v=abc123 now"))
        assertEquals("a link to youtube.com", say("https://youtu.be/abc123?si=xyz"))
        assertEquals("see a link to example.com.", say("see https://example.com/some/long/path/index.html."))
    }

    @Test
    fun aMessageThatIsOnlyALinkIsSomethingTheySent() {
        val s = SpeechText.clean("https://www.youtube.com/watch?v=abc")
        assertEquals("a link to youtube.com", s.text)
        assertTrue(s.sent)
    }

    @Test
    fun aShortenedLinkNamesNoDomain() {
        assertEquals("a link", say("https://bit.ly/3xYz"))
        assertEquals("look a link", say("look t.co/abc123"))
    }

    @Test
    fun onlyTheFirstLinkNamesItsDomain() {
        assertEquals("a link to a.com and a link", say("https://a.com/x and https://b.com/y"))
    }

    @Test
    fun aBareDomainIsALinkToo() {
        assertEquals("check a link to github.com", say("check github.com/pitcrew/pitcrew"))
    }

    // ---- emoji

    @Test
    fun repeatedAndMixedEmojiAreStrippedFromARealMessage() {
        assertEquals("see you soon", say("see you soon 😊😊😊😊"))
        assertEquals("happy birthday", say("🎉🎉 happy birthday 🎂🎂🎂"))
        assertEquals("ok", say("ok 👍🏽"))
        assertEquals("on my way", say("on my way 🚗💨"))
    }

    @Test
    fun aMessageOfOnlyEmojiSaysOneNameAtMost() {
        assertEquals("a thumbs up", say("👍"))
        assertEquals("a thumbs up", say("👍👍👍👍"))
        assertEquals("a laughing face", say("😂😂😂🤣"))
        assertEquals("a heart", say("❤️"))
        assertTrue(sent("😂"))
    }

    @Test
    fun anEmojiWithoutAKnownNameIsJustAnEmoji() {
        assertEquals("an emoji", say("🦖"))
    }

    @Test
    fun flagsKeycapsAndJoinedEmojiAreOneEmojiEach() {
        assertEquals("an emoji", say("🇮🇳"))
        assertEquals("an emoji", say("1️⃣"))
        assertEquals("a thumbs up", say("👍🏿"))
        assertEquals("hello", say("hello 👨‍👩‍👧‍👦"))
    }

    @Test
    fun asciiSmileysAreNotReadAsPunctuation() {
        assertEquals("a smiley face", say(":)"))
        assertEquals("a heart", say("<3"))
        assertEquals("thanks", say("thanks :) :D"))
    }

    @Test
    fun plainDigitsAndPunctuationAreNotEmoji() {
        assertEquals("room 42, 5 pm", say("room 42, 5 pm"))
        assertEquals("100% sure", say("100% sure"))
    }

    // ---- placeholders

    @Test
    fun attachmentPlaceholdersBecomeWhatWasSent() {
        val expected = mapOf(
            "[image]" to "a photo",
            "Photo" to "a photo",
            "📷 Photo" to "a photo",
            "[Photo]" to "a photo",
            "2 photos" to "2 photos",
            "Voice message" to "a voice message",
            "🎤 Voice message (0:12)" to "a voice message",
            "Sticker" to "a sticker",
            "GIF" to "a GIF",
            "Video" to "a video",
            "🎥 Video" to "a video",
            "Document" to "a document",
            "📍 Location" to "a location",
            "Contact" to "a contact",
            "Audio" to "an audio clip",
        )
        for ((placeholder, spoken) in expected) {
            val s = SpeechText.clean(placeholder)
            assertEquals(placeholder, spoken, s.text)
            assertTrue(placeholder, s.sent)
        }
    }

    @Test
    fun aCaptionTravelsWithItsAttachment() {
        assertEquals("a photo: look at this view", say("📷 look at this view"))
        assertEquals("a photo: look at this", say("Photo: look at this"))
        assertEquals("a voice message", say("🎙 Voice message"))
        assertEquals("a video: so funny", say("[video] so funny"))
    }

    @Test
    fun ordinaryWordsThatMentionAPhotoAreLeftAlone() {
        assertEquals("send me the photo please", say("send me the photo please"))
        assertFalse(sent("take a photo of it"))
    }

    // ---- quotes and prefixes

    @Test
    fun aQuotedReplyPrefixIsCutOff() {
        assertEquals("sure, I'll be there", say("> where are you?\nsure, I'll be there"))
        assertEquals("sure, I'll be there", say("↪ Rahul: where are you?\nsure, I'll be there"))
        assertEquals("ok sure", say("Replying to Rahul: ok sure"))
        assertEquals("fine", say("Replying to Rahul\nfine"))
    }

    @Test
    fun aMessageThatIsOnlyAQuoteKeepsTheQuote() {
        assertEquals("where are you?", say("> where are you?\n> "))
    }

    @Test
    fun aSenderPrefixAddedByTheAppIsNotReadTwice() {
        assertEquals("dinner at eight?", say("Priya: dinner at eight?", sender = "Priya"))
        assertEquals("note: bring cash", say("note: bring cash", sender = "Priya"))
    }

    // ---- numbers

    @Test
    fun aPhoneNumberIsSpokenInGroupsOfDigits() {
        assertEquals("call me on 9 8 7 6 5, 4 3 2 1 0", say("call me on 98765 43210"))
        assertEquals("plus 9 1, 9 8 7 6 5, 4 3 2 1 0", say("+91 98765 43210"))
        assertEquals("5 5 5, 1 2 3, 4 5 6 7", say("(555) 123-4567"))
        assertEquals("9 8 7, 6 5 4, 3 2 1 0", say("9876543210"))
    }

    @Test
    fun otherNumbersAreLeftAlone() {
        assertEquals("meet at 10:30 on 2026-12-19", say("meet at 10:30 on 2026-12-19"))
        assertEquals("it costs 1500", say("it costs 1500"))
        assertEquals("1500000 views", say("1500000 views"))
        assertEquals("version 1.2.3", say("version 1.2.3"))
    }

    // ---- left as written

    @Test
    fun abbreviationsAreLeftExactlyAsWritten() {
        assertEquals("lol brb ttyl omw", say("lol brb ttyl omw"))
        assertEquals("u r the best, thx", say("u r the best, thx"))
    }

    @Test
    fun repeatedPunctuationIsCollapsedAndFormattingMarksAreRemoved() {
        assertEquals("what??? no way!!!".replace("???", "?").replace("!!!", "!"), say("what??? no way!!!"))
        assertEquals("this is important", say("this is *important*"))
        assertEquals("this is important", say("_this_ is ~important~"))
    }

    @Test
    fun emptyOrUnreadableTextSaysSo() {
        assertEquals("a message I can't read", say(""))
        assertEquals("a message I can't read", say("   "))
    }
}
