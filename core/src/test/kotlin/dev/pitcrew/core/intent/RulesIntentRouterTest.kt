package dev.pitcrew.core.intent

import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesIntentRouterTest {
    private val router = RulesIntentRouter()
    private val threshold = CompositeIntentRouter.DEFAULT_THRESHOLD
    private val plain = RouterContext()
    private val ringing = RouterContext(incomingCall = IncomingCall("+4915112345", "Rahul"))
    private val playing = RouterContext(mediaPlaying = true)
    private val unread = RouterContext(
        unreadCount = 2,
        lastMessageRead = IncomingMessage("k", "com.whatsapp", "WhatsApp", "Rahul", null, "hi", 0L, true),
    )

    private fun assertRoutes(text: String, expected: Intent, context: RouterContext = plain) {
        val result = router.match(text, context)
        assertEquals("'$text'", expected, result.intent)
        assertTrue("'$text' confidence ${result.confidence} is below the threshold", result.confidence >= threshold)
        assertEquals(RouteSource.RULES, result.source)
    }

    private fun assertFallsThrough(text: String, context: RouterContext = plain) {
        val result = router.match(text, context)
        assertTrue("'$text' should fall through to the model but was ${result.intent} at ${result.confidence}", result.confidence < threshold)
    }

    private fun table(expected: Intent, context: RouterContext = plain, vararg phrases: String) {
        for (phrase in phrases) assertRoutes(phrase, expected, context)
    }

    @Test
    fun readMessages() = table(
        Intent.ReadMessages(), plain,
        "read my messages", "Read my messages.", "read messages", "read the messages", "read my new messages", "read my unread messages",
        "any new messages", "any new messages?", "do I have any messages", "do I have any new messages", "have I got any messages",
        "new messages", "unread messages", "check my messages", "check messages", "what are my messages", "what's new",
        "um, can you please read my messages", "please read my messages", "hey Pitcrew read my messages", "Okay Pitcrew, read my messages",
        "read me my messages", "read out my messages", "read me the latest message", "read my last message", "tell me my messages",
        "do I have any texts", "who texted me", "who messaged me", "read my notifications", "catch me up",
    )

    @Test
    fun readMessagesFrom() {
        assertRoutes("what did Rahul say", Intent.ReadMessages("Rahul"))
        assertRoutes("What did Rahul say?", Intent.ReadMessages("Rahul"))
        assertRoutes("what did rahul say", Intent.ReadMessages("Rahul"))
        assertRoutes("what did Mum send", Intent.ReadMessages("Mum"))
        assertRoutes("read messages from Rahul", Intent.ReadMessages("Rahul"))
        assertRoutes("read the message from Priya", Intent.ReadMessages("Priya"))
        assertRoutes("read Rahul's messages", Intent.ReadMessages("Rahul"))
        assertRoutes("any messages from Dad", Intent.ReadMessages("Dad"))
        assertRoutes("did Rahul text me", Intent.ReadMessages("Rahul"))
        assertRoutes("did Anita message", Intent.ReadMessages("Anita"))
        assertRoutes("messages from Sam", Intent.ReadMessages("Sam"))
        assertRoutes("what is Rahul saying", Intent.ReadMessages("Rahul"))
    }

    @Test
    fun pronounsReadTheLastMessage() {
        assertRoutes("what did he say", Intent.ReadMessages(), unread)
        assertRoutes("what did she say", Intent.ReadMessages(), unread)
        assertRoutes("what did they say", Intent.ReadMessages(), unread)
        assertRoutes("what does it say", Intent.ReadMessages(), unread)
        assertRoutes("read it", Intent.ReadMessages(), unread)
        assertRoutes("read that", Intent.ReadMessages(), unread)
        assertRoutes("read it to me", Intent.ReadMessages(), unread)
    }

    @Test
    fun readItWithNothingToReadFallsThrough() {
        assertFallsThrough("read it")
        assertFallsThrough("read that")
    }

    @Test
    fun replyWithText() {
        assertRoutes("reply I'm ten minutes away", Intent.Reply("I'm ten minutes away"))
        assertRoutes("Reply, I'm ten minutes away.", Intent.Reply("I'm ten minutes away"))
        assertRoutes("reply saying I'm ten minutes away", Intent.Reply("I'm ten minutes away"))
        assertRoutes("reply with yes", Intent.Reply("yes"))
        assertRoutes("reply that I'll be late", Intent.Reply("I'll be late"))
        assertRoutes("respond, on my way", Intent.Reply("on my way"))
        assertRoutes("write back I can't talk right now", Intent.Reply("I can't talk right now"))
        assertRoutes("text back running late", Intent.Reply("running late"))
        assertRoutes("um please reply I'm driving", Intent.Reply("I'm driving"))
        assertRoutes("can you reply I'm almost there", Intent.Reply("I'm almost there"))
        assertRoutes("reply \"see you soon\"", Intent.Reply("see you soon"))
        assertRoutes("Reply: Call you in five.", Intent.Reply("Call you in five"))
        assertRoutes("send a reply saying okay", Intent.Reply("okay"))
        assertRoutes("reply, Where are you? I'm outside!", Intent.Reply("Where are you? I'm outside!"))
    }

    @Test
    fun replyKeepsTheUsersWordsExactly() {
        val result = router.match("Reply, I'm 10 minutes away, don't wait for me.", plain)
        assertEquals(Intent.Reply("I'm 10 minutes away, don't wait for me"), result.intent)
        val curly = router.match("reply I\u2019ll be there", plain)
        assertEquals(Intent.Reply("I'll be there"), curly.intent)
    }

    @Test
    fun tellHimIsAReply() {
        assertRoutes("tell him I'm ten minutes away", Intent.Reply("I'm ten minutes away"))
        assertRoutes("tell her I'll call later", Intent.Reply("I'll call later"))
        assertRoutes("tell them that I'm stuck in traffic", Intent.Reply("I'm stuck in traffic"))
        assertRoutes("Tell him, I'm on my way.", Intent.Reply("I'm on my way"))
        assertRoutes("tell Rahul I'm running late", Intent.Reply("I'm running late", "Rahul"))
        assertRoutes("tell Rahul that I'm running late", Intent.Reply("I'm running late", "Rahul"))
    }

    @Test
    fun replyToSomeone() {
        assertRoutes("reply to Rahul saying I'm late", Intent.Reply("I'm late", "Rahul"))
        assertRoutes("reply to Rahul I'm late", Intent.Reply("I'm late", "Rahul"))
        assertRoutes("reply to Priya: ok", Intent.Reply("ok", "Priya"))
        assertRoutes("respond to him saying yes", Intent.Reply("yes"))
    }

    @Test
    fun bareReplyAsksForTheText() {
        assertRoutes("reply", Intent.Reply(""))
        assertRoutes("Reply.", Intent.Reply(""))
        assertRoutes("reply to him", Intent.Reply(""))
        assertRoutes("write back", Intent.Reply(""))
        assertRoutes("please respond", Intent.Reply(""))
        assertRoutes("reply to that message", Intent.Reply(""))
    }

    @Test
    fun sendMessageToSomeone() {
        assertRoutes("text Rahul that I'm late", Intent.SendMessage("Rahul", "I'm late"))
        assertRoutes("Text Rahul, I'm late.", Intent.SendMessage("Rahul", "I'm late"))
        assertRoutes("send a message to Mum saying I'll be late", Intent.SendMessage("Mum", "I'll be late"))
        assertRoutes("send a text to Dad saying call me", Intent.SendMessage("Dad", "call me"))
        assertRoutes("message Priya I'm on my way", Intent.SendMessage("Priya", "I'm on my way"))
        assertRoutes("whatsapp Sam saying see you at eight", Intent.SendMessage("Sam", "see you at eight"))
        assertRoutes("send Rahul a message saying hello", Intent.SendMessage("Rahul", "hello"))
        assertRoutes("send a message to Mum", Intent.SendMessage("Mum", ""))
        assertRoutes("send a whatsapp message to Anita saying I'm outside", Intent.SendMessage("Anita", "I'm outside"))
    }

    @Test
    fun media() {
        table(Intent.MediaPause, plain, "pause", "Pause.", "pause the music", "pause music", "please pause", "pause it", "pause the song", "stop the music", "stop the song", "stop playing", "pause playback", "pause the podcast", "stop playing music", "um pause")
        table(Intent.MediaPlay, plain, "play", "resume", "resume music", "resume the music", "resume playback", "play music", "play the music", "unpause", "continue playing", "start the music", "keep playing", "play something", "please resume")
        table(Intent.MediaNext, plain, "next", "next song", "next track", "Next one.", "skip", "skip this song", "skip it", "skip this track", "play the next song", "play next", "go to the next song", "change the song", "skip to the next track", "next please", "can you skip")
        table(Intent.MediaPrevious, plain, "previous", "previous song", "previous track", "go back", "go back a song", "last song", "play the previous song", "play the last track", "go to the previous track", "back to the last song", "previous please")
    }

    @Test
    fun bareMusicWordsResumeThePlayback() {
        table(Intent.MediaPlay, plain, "music", "Music.", "some music", "songs", "Songs.", "the music", "my music", "some songs", "tunes", "music please", "some music please", "um, music", "okay music", "okay google music")
        table(Intent.MediaPlay, playing, "music", "songs")
    }

    @Test
    fun volumeUp() = table(
        Intent.Volume(VolumeChange.UP), plain,
        "volume up", "Volume up.", "louder", "Louder.", "a bit louder", "make it louder", "make the music louder", "increase volume", "increase the volume",
        "raise the volume", "turn it up", "turn up the volume", "turn the volume up", "turn the music up", "crank it up", "more volume", "louder please",
        "okay google volume up", "please turn it up", "turn it up a bit", "sound up", "boost the volume",
    )

    @Test
    fun volumeDown() = table(
        Intent.Volume(VolumeChange.DOWN), plain,
        "volume down", "Volume down.", "quieter", "Quieter.", "softer", "reduce volume", "Reduce volume.", "reduce the volume", "decrease volume", "lower the volume",
        "turn it down", "turn down the volume", "turn the volume down", "turn the music down", "make it quieter", "a bit quieter", "less volume",
        "quieter please", "okay we will reduce volume", "bring it down", "lower", "turn it down a bit",
    )

    @Test
    fun muteAndUnmute() {
        table(Intent.Volume(VolumeChange.MUTE), plain, "mute", "Mute.", "mute it", "mute the volume", "mute the sound", "volume off", "okay google mute")
        table(Intent.Volume(VolumeChange.UNMUTE), plain, "unmute", "Unmute.", "un mute", "unmute it", "unmute the music", "sound on", "volume back on")
        // Muting the music itself is still a pause.
        table(Intent.MediaPause, plain, "mute the music", "mute the song", "mute the radio")
    }

    @Test
    fun volumeWordsWithoutAnActionDoNotRoute() {
        for (phrase in listOf("volume", "the volume", "what's the volume", "up", "down", "turn it", "louder than a bomb", "make it", "quiet")) {
            val result = router.match(phrase, plain)
            assertTrue("'$phrase' became ${result.intent} at ${result.confidence}", result.intent !is Intent.Volume || result.confidence < threshold)
        }
    }

    @Test
    fun quietPhrasingsPauseTheMusic() {
        // Said with or without music playing: they name the music.
        for (context in listOf(plain, playing)) {
            table(
                Intent.MediaPause, context,
                "mute the music", "mute the song", "mute the radio", "kill the music", "kill the tunes", "kill the sound", "cut the music",
                "hush the music", "shush the radio", "quiet the music", "silence the music", "turn the music off", "shut the music off",
                "shut off the music", "switch off the radio", "turn off the tunes", "can you kill the music", "please mute the music",
                "Hey Pitcrew, kill the music.",
            )
        }
    }

    @Test
    fun quietRequestsAboutTheRoomPauseOnlyWhilePlaying() {
        val phrases = listOf("I need some quiet", "give me some quiet", "can we have some peace and quiet", "that's too loud", "be quiet", "keep it quiet", "stay silent")
        for (phrase in phrases) {
            assertRoutes(phrase, Intent.MediaPause, playing)
            // With nothing playing these are how a driver hushes the assistant: never a media action.
            assertFallsThrough(phrase, plain)
        }
    }

    @Test
    fun bareQuietWordsPauseOnlyWhilePlaying() {
        for (phrase in listOf("hush", "quiet", "shush", "Hush!", "be quiet", "silence", "turn it off", "turn that off", "switch it off", "shut it off", "cut it off", "kill it")) {
            assertRoutes(phrase, Intent.MediaPause, playing)
        }
        // Nothing is playing, so there is nothing to hush: the model gets to decide.
        for (phrase in listOf("hush", "quiet", "shush", "turn it off", "turn that off", "kill it")) assertFallsThrough(phrase, plain)
    }

    @Test
    fun turnItOffStillDeclinesARingingCall() {
        val both = RouterContext(incomingCall = IncomingCall("+4915112345", "Rahul"), mediaPlaying = true)
        assertRoutes("turn it off", Intent.RejectCall, ringing)
        assertRoutes("cut it off", Intent.RejectCall, ringing)
        assertRoutes("turn it off", Intent.RejectCall, both)
    }

    @Test
    fun anotherSongSkips() {
        for (context in listOf(plain, playing)) {
            table(
                Intent.MediaNext, context,
                "skip", "skip this", "skip that", "skip song", "skip this song", "play something else",
                "put something else on", "throw on something else", "give me something else", "next one", "the next one", "next one please",
                "change the song", "change the track", "another one", "another song", "a different song", "play a different song", "play another one",
                "I'm sick of this song", "I am tired of this track", "I don't like this song", "not this song",
                "not this one again", "this song sucks", "this track is boring", "can you skip this", "could you play something different",
            )
        }
        assertRoutes("I'm sick of this", Intent.MediaNext, playing)
        assertRoutes("sick of this", Intent.MediaNext, playing)
    }

    @Test
    fun bareSomethingElseSkipsOnlyWhileMusicPlays() {
        for (phrase in listOf("something else", "something different", "something new", "anything else", "switch it up", "change it up", "mix it up")) {
            assertRoutes(phrase, Intent.MediaNext, playing)
            // A plausible answer to "what would you like to hear?" or "anything else?": the session and the model decide.
            assertFallsThrough(phrase, plain)
        }
    }

    @Test
    fun bareSomethingElseIsAGuessThatStillRoutes() {
        val result = router.match("something else", playing)
        assertEquals(Intent.MediaNext, result.intent)
        assertEquals(RulesIntentRouter.MEDIUM, result.confidence, 0f)
        assertEquals(RulesIntentRouter.STRONG, router.match("play a different song", plain).confidence, 0f)
    }

    @Test
    fun goingBackAndPlayingAgainIsPrevious() = table(
        Intent.MediaPrevious, plain,
        "previous", "go back", "play that again", "play that song again", "play it again", "play the last one again", "play the last song again",
        "replay", "replay that", "replay the song", "replay the last song", "restart the song", "restart this track", "start this song over",
        "go back a song", "go back one song", "take it back one", "play it back", "previous please", "can you go back",
    )

    @Test
    fun anybodyMessagedMeReadsMessages() = table(
        Intent.ReadMessages(), plain,
        "any messages", "any messages?", "anybody text me", "anyone text me", "did anyone message", "did anyone message me", "did anybody text me",
        "has anybody pinged me", "has anybody pinged me lately", "has anyone messaged me recently", "has somebody texted me", "somebody pinged me",
        "anybody message me", "did anyone text me today", "pinged me", "any pings", "any new pings", "what did I miss", "what have I missed",
        "what did I miss while I was driving", "anything I missed", "I got pinged", "who pinged me", "anybody message me yet",
    )

    @Test
    fun namedSendersStillRouteToThatSender() {
        // "anybody"-style words must not be taken for a name.
        assertRoutes("did Rahul text me", Intent.ReadMessages("Rahul"))
        assertRoutes("did Anita message", Intent.ReadMessages("Anita"))
        assertRoutes("has Priya pinged me", Intent.ReadMessages("Priya"))
    }

    @Test
    fun casualMusicWordsInOtherSentencesAreNotCommands() {
        for (phrase in listOf(
            "kill the engine", "kill the lights", "mute my microphone", "cut the grass", "hush puppies are shoes", "keep it quiet at the library",
            "I need some coffee", "something else came up", "I want something else for dinner", "play it by ear",
            "I'm sick of this traffic", "I'm tired of this weather", "this road is boring", "this song reminds me of you", "not this exit",
            "go back to the highway", "go back home", "replay the match highlights", "restart the navigation", "restart my phone",
            "anybody home", "anybody know a good restaurant", "did anyone call", "anyone want a coffee", "somebody left the lights on",
            "turn off the heater", "turn off the lights", "shut the window", "pinged the server", "ping google",
        )) {
            val result = router.match(phrase, plain)
            assertTrue("'$phrase' became ${result.intent} at ${result.confidence}", result.confidence < threshold || result.intent is Intent.FreeForm)
            val whilePlaying = router.match(phrase, playing)
            assertTrue("'$phrase' while playing became ${whilePlaying.intent} at ${whilePlaying.confidence}", whilePlaying.confidence < threshold || whilePlaying.intent is Intent.FreeForm)
        }
    }

    @Test
    fun bareTurnItOffWithoutMusicOrCallIsNotAnAction() {
        val result = router.match("turn it off", plain)
        assertTrue(result.confidence < threshold)
        assertFallsThrough("sick of this", plain)
        assertFallsThrough("I'm sick of this", plain)
    }

    @Test
    fun playSomething() {
        assertRoutes("play some jazz", Intent.MediaPlayQuery("some jazz"))
        assertRoutes("Play some jazz.", Intent.MediaPlayQuery("some jazz"))
        assertRoutes("play Bohemian Rhapsody", Intent.MediaPlayQuery("Bohemian Rhapsody"))
        assertRoutes("play Bohemian Rhapsody by Queen", Intent.MediaPlayQuery("Bohemian Rhapsody by Queen"))
        assertRoutes("play my workout playlist", Intent.MediaPlayQuery("my workout playlist"))
        assertRoutes("play some jazz please", Intent.MediaPlayQuery("some jazz"))
        assertRoutes("play me some Beatles", Intent.MediaPlayQuery("some Beatles"))
        assertRoutes("put on some relaxing music", Intent.MediaPlayQuery("some relaxing music"))
        assertRoutes("listen to the news podcast", Intent.MediaPlayQuery("the news podcast"))
        assertRoutes("I want to listen to Coldplay", Intent.MediaPlayQuery("Coldplay"))
        assertRoutes("can you play Taylor Swift", Intent.MediaPlayQuery("Taylor Swift"))
        assertRoutes("play songs by Adele on Spotify", Intent.MediaPlayQuery("songs by Adele on Spotify"))
    }

    @Test
    fun calls() {
        table(Intent.AnswerCall, ringing, "answer", "Answer.", "answer it", "answer the call", "pick up", "pick up the phone", "pick it up", "take the call", "accept", "accept the call", "please answer", "can you answer that", "yes answer it")
        table(Intent.RejectCall, ringing, "decline", "reject", "ignore", "ignore it", "dismiss", "hang up", "decline the call", "reject the call", "end the call", "don't answer", "send it to voicemail", "please decline")
        // Unambiguous phrasings work without a ringing call too, so the session can say there is none.
        assertRoutes("answer the call", Intent.AnswerCall, plain)
        assertRoutes("pick up the phone", Intent.AnswerCall, plain)
        assertRoutes("decline", Intent.RejectCall, plain)
        assertRoutes("reject the call", Intent.RejectCall, plain)
    }

    @Test
    fun ambiguousCallWordsNeedARingingCall() {
        assertFallsThrough("answer", plain)
        assertFallsThrough("pick up", plain)
        assertFallsThrough("ignore", plain)
        assertFallsThrough("accept", plain)
    }

    @Test
    fun time() = table(
        Intent.WhatTime, plain,
        "what time is it", "What time is it?", "what's the time", "what is the time", "what time is it now", "tell me the time",
        "what's the time right now", "current time", "do you have the time", "time please", "got the time", "what time is it right now",
        "please tell me the time", "um what's the time",
    )

    @Test
    fun stopDriving() = table(
        Intent.Stop, plain,
        "stop driving mode", "Stop driving.", "stop driving", "end driving mode", "exit driving mode", "turn off driving mode",
        "quit driving mode", "please stop driving mode", "stop the session", "end session", "shut down pitcrew", "stop pitcrew",
        "I'm done driving", "goodbye Pitcrew", "can you stop driving mode",
    )

    @Test
    fun thingsSaidInConversationDoNotEndTheSession() {
        // Natural replies to "where are you?" must never be taken as a command to stop.
        for (phrase in listOf("I'm home", "I'm here", "I'm there", "I'm parked", "I've arrived", "we're done", "that's all", "I'm done")) {
            assertFallsThrough(phrase)
        }
    }

    @Test
    fun bareStopIsNotStopDriving() {
        assertFallsThrough("stop", plain)
        assertFallsThrough("stop it", plain)
        assertFallsThrough("cancel", plain)
        // With music playing, "stop" means pause. It never ends the session.
        assertRoutes("stop", Intent.MediaPause, playing)
        assertRoutes("quiet", Intent.MediaPause, playing)
        val result = router.match("stop", playing)
        assertTrue(result.intent !is Intent.Stop)
    }

    @Test
    fun stopTheMusicIsNotStopDriving() {
        assertRoutes("stop the music", Intent.MediaPause)
        assertRoutes("stop the music please", Intent.MediaPause)
        assertRoutes("stop playing", Intent.MediaPause)
    }

    @Test
    fun repeat() = table(
        Intent.Repeat, plain,
        "repeat that", "Repeat that.", "repeat", "say that again", "say it again", "what did you say", "come again", "pardon",
        "can you repeat that", "please repeat that", "one more time", "what was that", "say again", "repeat it",
    )

    @Test
    fun help() = table(
        Intent.Help, plain,
        "help", "Help!", "help me", "what can you do", "What can you do?", "what can I say", "what are your commands", "how do I use you",
        "please help", "um what can you do", "show me what you can do",
    )

    // --- Negatives: these must never be taken for a command. ---

    @Test
    fun smallTalkFallsThrough() {
        for (phrase in listOf(
            "what's the weather like", "how far is the airport", "tell me a joke", "tell me about the moon", "who won the match",
            "how are you", "what is the capital of France", "set an alarm for seven", "navigate home", "call Rahul",
            "what's the speed limit here", "is it going to rain", "I like jazz", "how long until we get there", "thank you",
            "good morning", "what's your name", "I need coffee", "remind me to buy milk",
            // Volume words in a sentence about something else:
            "the volume of the sale", "volume one of the series", "turn up at seven", "turn down the offer", "mute my microphone",
            "lower the price", "up the road", "sound check", "music festival tickets", "music teacher",
        )) assertFallsThrough(phrase)
    }

    @Test
    fun wordsInsideOtherSentencesAreNotCommands() {
        for (phrase in listOf(
            "I want to play football", "read me a story", "read the news", "what time is the meeting", "what time does the shop open",
            "next to the bank", "skip the toll road", "the song was good", "my mother used to answer the phone", "pause for a moment and think",
            "play along", "did you pick up the groceries", "stop at the next petrol station", "send help", "message in a bottle",
            "who was the previous president", "the last time I checked", "I'll answer later",
        )) {
            val result = router.match(phrase, plain)
            // Some of these may legitimately match as low-confidence text, none may be a confident command.
            assertTrue("'$phrase' became ${result.intent} at ${result.confidence}", result.confidence < threshold || result.intent is Intent.FreeForm)
        }
    }

    @Test
    fun emptyAndNoiseFallThrough() {
        assertFallsThrough("")
        assertFallsThrough("   ")
        assertFallsThrough("um")
        assertFallsThrough("uh, hmm")
        assertFallsThrough("...")
        assertFallsThrough("Pitcrew")
    }

    @Test
    fun freeFormKeepsTheOriginalText() {
        val result = router.match("  What's the capital of France?  ", plain)
        assertEquals(Intent.FreeForm("What's the capital of France?"), result.intent)
        assertEquals(0f, result.confidence, 0f)
    }

    @Test
    fun routingIsCaseAndPunctuationInsensitive() {
        val variants = listOf("READ MY MESSAGES", "Read, my messages!", "read   my   messages", "  read my messages  ", "Read my messages?!", "read-my-messages")
        for (v in variants) assertRoutes(v, Intent.ReadMessages())
    }
}
