package dev.pitcrew.core.intent

/**
 * Fast, model-free [IntentRouter]. A table of patterns covers the common phrasings of every
 * [Intent]; the text is normalised first (case, punctuation and fillers such as "um", "please" or
 * "can you" are ignored). Nothing here allocates a model or does I/O, so it answers in microseconds.
 *
 * A confident match returns [RouteSource.RULES] with [STRONG] or [MEDIUM] confidence. Anything
 * unclear returns a low-confidence result, usually [Intent.FreeForm], so that [CompositeIntentRouter]
 * can hand it to the model. Commands that only make sense in some state ("answer" with no call
 * ringing, "stop" with no music) come back below [CompositeIntentRouter.DEFAULT_THRESHOLD] unless
 * [RouterContext] says the state holds.
 *
 * The router never yields yes or no: the session reads those with [Confirmation].
 */
public class RulesIntentRouter : IntentRouter {
    override suspend fun route(utterance: String, context: RouterContext): RouteResult = match(utterance, context)

    /** Synchronous form of [route], for callers that are not in a coroutine. */
    public fun match(utterance: String, context: RouterContext = RouterContext()): RouteResult {
        val cleaned = UtteranceText.clean(utterance)
        val n = UtteranceText.normalise(utterance)
        if (n.isEmpty()) return noMatch(utterance)
        for (rule in rules) {
            val result = rule(cleaned, n, context)
            if (result != null) return RouteResult(result.first, result.second, RouteSource.RULES)
        }
        return noMatch(utterance)
    }

    private fun noMatch(utterance: String) = RouteResult(Intent.FreeForm(utterance.trim()), 0f, RouteSource.RULES)

    public companion object {
        /** An unambiguous phrase. */
        public const val STRONG: Float = 0.95f

        /** A likely phrase that depends on context or could mean something else. */
        public const val MEDIUM: Float = 0.8f

        /** A guess, below the default threshold of [CompositeIntentRouter]. */
        public const val WEAK: Float = 0.5f

        private val pronouns = setOf("him", "her", "them", "it", "that", "this", "he", "she", "they", "me", "you", "us", "back", "the", "a", "my", "your")
        private val mediaNouns = "(?:the |my |some )?(?:music|song|songs|track|tracks|playback|audio|podcast|podcasts|media|video|playlist|radio)"
        private val unreadWords = "(?:new |unread |latest |last |recent |all |any |my |the |your |of my |of the )*"
        private val ctx = RegexOption.IGNORE_CASE

        private fun r(pattern: String) = Regex(pattern, ctx)

        private fun hit(intent: Intent, confidence: Float): Pair<Intent, Float> = intent to confidence

        private val helpRx = r("""^(?:help|help me|help please|what can you do|what all can you do|tell me what you can do|how to use you|what can i say|what can i ask|what do you do|what are your commands|what are you able to do|how (?:do|does) (?:i use|this work|it work|you work)|show me what you can do|commands|options|what are my options|how do i use (?:you|this|pitcrew))$""")
        private val repeatRx = r("""^(?:repeat|repeat that|repeat it|repeat that please|say that again|please say that again|repeat once again|say it again|say again|say once more|what did you (?:just )?say|come again|pardon|pardon me|sorry what|sorry|what was that|once more|again|one more time|can you repeat that|could you repeat that|i didn't (?:catch|hear) that|i missed that|what|huh|eh)$""")
        private val timeRx = r("""^(?:what(?:'s| is)?(?: the)? time(?: is it)?(?: right)?(?: now)?|what time is it(?: right)?(?: now)?|(?:tell me|give me|say) the (?:current )?time|(?:the )?current time|(?:the )?time now|do you (?:have|know) the time|got the time|(?:the )?time|time please|have you got the time|time what is it|what time is going on|what(?:'s| is) the time right now|what(?:'s| is) the time now)$""")
        private val stopDrivingRx = r("""^(?:(?:stop|end|exit|quit|leave|finish|close|cancel|terminate|turn off|switch off|shut down|shut off|disable)(?: the| my)?(?: driving| pitcrew| pit crew)(?: mode| session| assistant)?|(?:stop|end|exit|quit|finish|close|terminate)(?: the)? session|(?:stop|end|exit|quit|turn off|shut down|switch off) (?:driving|pitcrew|pit crew|listening)(?: mode| session)?|(?:i'm|i am) done driving|goodbye pitcrew|bye pitcrew|good bye pitcrew)$""")

        private val pauseRx = r("""^(?:pause(?: $mediaNouns| it| that| this| playing| the playback)?|stop(?: playing| $mediaNouns| it playing| the playback| that| this)|stop(?: playing)? $mediaNouns|halt $mediaNouns|mute $mediaNouns|turn off $mediaNouns|silence $mediaNouns|stop playing $mediaNouns|pause playing|hold the music|i want to stop $mediaNouns)$""")
        private val bareStopRx = r("""^(?:stop|stop it|quiet|be quiet|shush|silence|enough|shut up|hush|that's enough|stop talking)$""")
        private val playRx = r("""^(?:play|play $mediaNouns|play it|play that|resume|resume $mediaNouns|resume playing|resume playback|continue|continue playing|continue $mediaNouns|continue playback|unpause|un pause|start $mediaNouns|start playing|start the music|keep playing|play again|restart playing|turn on $mediaNouns|put on $mediaNouns|put the music on|get the music going|play something|play some music|play me some music|play music|turn $mediaNouns on|play $mediaNouns again|start playing $mediaNouns again|go on|(?:the |my |some )?(?:music|songs?|tunes?)(?: please| now)?|some (?:music|songs|tunes) please)$""")
        private val nextRx = r("""^(?:next|next (?:song|track|one|tune|episode|chapter|video|podcast)|skip|skip (?:it|this|that|ahead|forward)|skip (?:this |that |the )?(?:song|track|one|tune|episode)|play (?:the )?next(?: one| song| track| tune| episode)?|(?:go to|go on to|move to|jump to) (?:the )?next(?: one| song| track| tune)?|change (?:the )?(?:song|track|tune)|switch (?:the )?(?:song|track|tune)|forward|go forward|(?:another|different) (?:song|track|one|tune)|next please|change the song yaar|skip it i don't want this song|skip to (?:the )?next(?: one| song| track)?)$""")
        private val previousRx = r("""^(?:previous|previous (?:song|track|one|tune|episode)|last (?:song|track|tune)|go back|go back (?:a|one) (?:song|track)|go back to the (?:last|previous)(?: song| track| one)?|back|back a (?:song|track)|play (?:the )?(?:previous|last)(?: one| song| track| tune)?|(?:go to|go on to|move to|jump to) (?:the )?(?:previous|last)(?: one| song| track| tune)?|(?:the )?song before(?: this)?|rewind|(?:take me )?back to (?:the )?(?:last|previous)(?: song| track| one)?|previous please|back song|play (?:the )?(?:previous|last) song (?:once|again))$""")

        // Casual phrasings, each fully anchored. "Turn it off" and the bare quiet words only mean the music when
        // something is playing; the ones with a media noun mean it anyway.
        private val soundNouns = "(?:the |my |this |that )?(?:music|song|songs|track|tracks|tunes?|radio|audio|sound|noise|playback|podcast|podcasts|media|video|playlist)"
        private val pauseCasualRx = r("""^(?:(?:hush|shush|quiet|silence|kill|cut|mute|stop|pause) $soundNouns|(?:kill|cut|shut|switch|turn) off $soundNouns|(?:turn|switch|shut|cut|kill) $soundNouns off)$""")
        // Said about the room, not the music, so they only count while music plays: "be quiet" is how people hush the assistant.
        private val quietPleaseRx = r("""^(?:(?:i need|give me|let's have|can we have|can we get)(?: some| a bit of| a little)? (?:quiet|silence|peace and quiet)|(?:be|keep it|stay) (?:quiet|silent)|that's too loud)$""")
        private val turnOffRx = r("""^(?:(?:turn|switch|shut|cut|kill) (?:it|that|this) off|(?:turn|switch|shut|cut|kill) off (?:it|that|this)|kill (?:it|that))$""")
        private val anotherSongNoun = "(?:song|track|tune|one)"
        private val somethingElseRx = r("""^(?:the next(?: one| song| track| tune)|something else|something different|something new|anything else|another one|(?:a )?different (?:one|song|track|tune)|(?:play|put on|throw on|give me|let's have|let's hear)(?: me)? (?:(?:something|anything) (?:else|different|new)|another(?: (?:one|song|track|tune))?|a (?:different|new) (?:song|track|tune|one))|(?:put|throw|stick) (?:something else|anything else|another one|another song|another track|a different $anotherSongNoun) on|switch it up|change it up|mix it up|(?:i'm|i am|i was) (?:sick|tired|bored) (?:of|with) (?:this|that) $anotherSongNoun|(?:i )?(?:don't|do not) (?:like|want) (?:this|that) $anotherSongNoun|not (?:this|that) $anotherSongNoun(?: again)?|(?:this|that) $anotherSongNoun (?:sucks|is (?:bad|awful|terrible|boring)))$""")
        private val sickOfThisRx = r("""^(?:(?:i'm|i am|i was) )?(?:sick|tired|bored) of (?:this|that|it)$""")
        private val replayRx = r("""^(?:play (?:that|this|it|the (?:last|previous)(?: song| track| one)?) (?:song |track |one )?(?:again|back)|replay(?: (?:that|this|it|the (?:song|track|last(?: song| track| one)?)))?|restart (?:the |this |that )?(?:song|track)|start (?:the |this |that )(?:song|track) (?:over|again)|(?:go|take it) back (?:one|a)(?: song| track)?|play it back)$""")
        private val pingedRx = r("""^(?:(?:did|has|have|does|do) )?(?:anyone|anybody|someone|somebody)(?: (?:has|have|had))? (?:text|texted|texts|texting|message|messaged|messages|ping|pinged|pings|whatsapped|written|wrote|write|sent|send|get back to|got back to|reached out to|contact|contacted)(?: me| to me| anything| me anything| a message| me a message| me a text| a text)?(?: lately| recently| today| tonight| just now| yet| meanwhile| while i was driving)?$|^(?:any|got any|have i got any|do i have any|did i get any|any new) (?:pings?|dms?|whatsapps?)$|^(?:i )?(?:got|was|have been) (?:pinged|messaged|texted)(?: by (?:anyone|anybody))?$|^(?:pinged|texted|messaged) me$|^(?:who|anyone|anybody) (?:pinged|texted|messaged)(?: me)?$|^(?:anything|something) (?:i|that i) missed$|^(?:what|anything) (?:did i|have i|i've|i have) (?:miss|missed)(?: so far| lately| while (?:i was|we were) driving)?$""")

        // Loudness of the music stream. "Turn it up" is about the volume, "turn it off" about the music itself.
        private val volumeNoun = "(?:the |my |this |that )?(?:volume|sound|music|audio|radio|songs?|tunes?)"
        private val volumeUpRx = r("""^(?:(?:volume|sound) (?:up|higher|louder)|(?:increase|raise|boost|up|bump up|pump up|crank up|turn up) (?:the )?(?:volume|sound)|(?:turn|crank|pump|bump|put|pump) (?:it|that|this|$volumeNoun) up|(?:turn|crank|pump|bump) up (?:it|that|this|$volumeNoun)|louder|a (?:bit|little|touch) louder|(?:make|get) (?:it|that|this|$volumeNoun) (?:a (?:bit|little|touch) )?louder|more volume|increase volume|raise volume|louder please|turn it up a (?:bit|little|notch)|(?:volume|sound) (?:up|louder) (?:a (?:bit|little|notch))?)$""")
        private val volumeDownRx = r("""^(?:(?:volume|sound) (?:down|lower|quieter|softer)|(?:reduce|decrease|lower|drop|turn down|bring down|cut) (?:the )?(?:volume|sound)|(?:turn|bring|put|keep) (?:it|that|this|$volumeNoun) down|(?:turn|bring) down (?:it|that|this|$volumeNoun)|quieter|softer|lower|lower $volumeNoun|put (?:the )?(?:volume|sound) (?:a )?little low|a (?:bit|little|touch) (?:quieter|softer|lower)|(?:make|get) (?:it|that|this|$volumeNoun) (?:a (?:bit|little|touch) )?(?:quieter|softer|lower)|less volume|reduce volume|decrease volume|lower volume|quieter please|turn it down a (?:bit|little|notch)|(?:volume|sound) (?:down|lower|quieter|softer) (?:a (?:bit|little|notch))?)$""")
        private val volumeMuteRx = r("""^(?:mute|mute (?:it|that|this|the (?:volume|sound|audio)|volume|sound)|silence the (?:volume|sound)|volume (?:off|zero|to zero)|make it mute|zero volume|no sound)$""")
        private val volumeUnmuteRx = r("""^(?:un ?mute|un ?mute (?:it|that|this|the (?:volume|sound|audio|music)|volume|sound|music)|sound (?:on|back on)|volume (?:on|back on|back)|turn the (?:sound|volume) back on)$""")

        private val answerRx = r("""^(?:answer|answer (?:it|that|this|the call|the phone|that call|this call|the incoming call|call|my phone|the phone call)|pick up|pick (?:it|that|this) up|pick up (?:the )?(?:phone|call)|pick up (?:that|this|the incoming) call|take (?:the|this|that) call|(?:attend|receive) (?:the |this |that )?(?:call|phone)|attend|take it|accept|accept (?:the|this|that|it)(?: call)?|accept call|get (?:the )?(?:phone|call|it)|i'll take (?:it|that|the call)|connect me|put (?:it|them|him|her) through|yes answer(?: it)?|answer please|answer now)$""")
        private val answerStrongRx = r("""^(?:answer (?:the|that|this|my|the incoming) (?:call|phone|phone call)|pick up (?:the )?(?:phone|call)|pick up (?:that|this|the incoming) call|take (?:the|this|that) call|(?:attend|receive) (?:the |this |that )?call|accept (?:the|this|that)(?: incoming)? call|accept call|answer call)$""")
        private val rejectRx = r("""^(?:decline|decline (?:it|that|this|the call|that call|this call|the incoming call|the phone|call)|reject|reject (?:it|that|this|the call|that call|this call|the incoming call|call)|ignore|ignore (?:it|that|this|the call|that call|this call|the call please)|dismiss|dismiss (?:it|that|the call|this call)|hang up|hang up (?:on (?:him|her|them|it)|the (?:phone|call))|end (?:the |this |that )?call|(?:don't|do not) (?:answer|pick up)(?: it| that| the call| the phone)?|not now|send (?:it )?to voicemail|(?:turn|cut) (?:it|the call) off|refuse(?: the call| it)?|cut the call|silence the call|no don't answer)$""")
        private val rejectStrongRx = r("""^(?:decline|reject|hang up|end (?:the |this |that )?call|(?:decline|reject|ignore|dismiss) (?:the |this |that |the incoming )?call|(?:don't|do not) (?:answer|pick up)(?: it| that| the call)?|send (?:it )?to voicemail|refuse (?:the )?call|cut the call)$""")

        private val readRx = r("""^(?:(?:read|play|check|open|show|get|tell me|give me|say|list|announce)(?: me)?(?: out)? $unreadWords(?:text |chat |whatsapp |sms )?messages?(?: out| aloud| to me)?|(?:read|play|check|open|get)(?: me)? (?:the |my |any )?(?:new|unread|latest|last|recent|incoming) (?:text|chat|whatsapp|sms|messages?)s?|(?:any|have i got any|do i have any|do i have|have i got|are there any|got any|is there a|is there any|is there)(?: new| unread)? (?:text |chat |whatsapp |sms )?messages?(?: for me| waiting)?|new messages?|unread messages?|my messages?|messages?|read(?: it| them| that| this| that message| it out| them out| it to me| them to me| the message| the messages| aloud| out loud| it aloud| it out loud)?|what(?:'s| is| are) (?:my|the) (?:new |unread |latest |last )?messages?|what(?:'s| is) new|what did (?:he|she|they|it) (?:say|send|write|text)|what does (?:it|that|the message) say|what(?:'s| is) the message|what was the message|who (?:texted|messaged|wrote|sent)(?: me)?|who(?:'s| is) (?:texting|messaging) me|who was that from|who is it from|who sent (?:it|that|this|the message)|do i have (?:a |any )?(?:new )?(?:text|texts|notification|notifications)|(?:any|check) (?:new )?(?:texts|notifications|whatsapps)|read(?: me)? (?:my )?notifications|catch me up|anything new|what did i miss|what have i missed|any new messages? (?:came|come)|(?:tell me )?what messages? (?:i got|have i got|did i get)|read (?:out )?(?:the |my )?whatsapp messages?)$""")
        private val readFromRx = listOf(
            r("""^(?:what did|what does|what has|what's|what is|what was) (?<name>[a-z][a-z' ]{0,24}?) (?:say|send|write|text|message|said|sent|wrote|texted|messaged|want|just say|just send|just write)(?: to me| me)?$"""),
            r("""^(?:read|play|check|open|show|get|tell me|give me|say|announce)(?: me)?(?: (?:the|my|any|all))?(?: (?:new|unread|latest|last|recent))? (?:text |chat |whatsapp |sms )?messages? (?:from|by|of) (?<name>[a-z][a-z' ]{0,24})$"""),
            r("""^(?:read|play|check|open|show|get|tell me|give me|say|announce)(?: me)? (?<name>[a-z][a-z']{0,24})(?:'s|s') (?:new |latest |last |unread |recent )?(?:text |chat |whatsapp |sms )?messages?$"""),
            r("""^(?:(?:any|is there any|do i have any|have i got any)(?: new)? (?:messages?|texts?|whatsapps?)|anything|any news|any update) from (?<name>[a-z][a-z' ]{0,24})$"""),
            r("""^(?:did|has|have) (?<name>[a-z][a-z' ]{0,24}?) (?:text|texted|message|messaged|ping|pinged|write|wrote|send|sent|say|said|reply|replied|write back|written)(?: me| anything| back| to me)?$"""),
            r("""^(?:what(?:'s| is) (?<name>[a-z][a-z' ]{0,24}?) (?:saying|texting|messaging|writing)|what(?:'s| is) (?:the )?(?:latest|last) from (?<name2>[a-z][a-z' ]{0,24}))$"""),
            r("""^(?:messages?|texts?) from (?<name>[a-z][a-z' ]{0,24})$"""),
            r("""^(?:read|check|play) (?<name>[a-z][a-z']{0,24}) (?:messages?|text|texts)$"""),
        )

        private val replyBare = r("""^(?:reply|respond|write back|text back|message back|send (?:a )?reply|send (?:him|her|them) (?:a )?(?:reply|message|text)|answer (?:him|her|them)|write (?:him|her|them) back|get back to (?:him|her|them)|reply to (?:him|her|them|it|that|this|the message|that message|this message))$""")
        private val replyToRx = r("""^(?:reply|respond|write back|text back|message back|answer) to (?<to>[a-z][a-z']{0,24})(?<sep>\s*(?:[,:;]|saying|with|that|says|and say|telling (?:him|her|them)(?: that)?|and tell (?:him|her|them)(?: that)?)?)\s*(?<text>.*)$""")
        private val replyTextRx = r("""^(?:reply|respond|write back|text back|message back|send (?:a )?reply|send (?:him|her|them) (?:a )?(?:reply|message|text)|get back to (?:him|her|them))(?: (?:saying|with|that|says|and say|and tell (?:him|her|them)(?: that)?|:))?[\s,:;-]+(?<text>.+)$""")
        private val tellRx = r("""^(?:tell|let|text|message|write to|say to|send)\s+(?<to>him|her|them|(?!me\b|us\b|you\b)[a-z][a-z']{0,24})(?<mid>\s+(?:that|know that|know|a message|a text|saying|:)?)?[\s,:;-]+(?<text>.+)$""")
        private val sendMsgPatterns = listOf(
            r("""^(?:send|write|compose)(?: a| an)? (?:new )?(?:text |chat |whatsapp |sms )?(?:message|text|whatsapp|sms)(?: message)? to (?<to>[a-z][a-z' ]{0,24}?)\s*(?:[,:;]|\bsaying\b|\bthat says\b|\bsays\b|\bthat\b|\bwith\b|\btelling (?:him|her|them)\b)\s*(?<text>.*)$"""),
            r("""^(?:send|write|compose)(?: a| an)? (?:new )?(?:text |chat |whatsapp |sms )?(?:message|text|whatsapp|sms)(?: message)? to (?<to>[a-z][a-z']{0,24})(?<text>)$"""),
            r("""^(?:send|write|compose)(?: a| an)? (?:new )?(?:text |chat |whatsapp |sms )?(?:message|text|whatsapp|sms)(?: message)? to (?<to>[a-z][a-z']{0,24}) (?<text>(?:i|i'm|i'll|we|we're|we'll)\b.+)$"""),
            r("""^(?:send|shoot|drop|write) (?<to>[a-z][a-z']{0,24}) (?:a |an )?(?:new )?(?:text |chat |whatsapp |sms )?(?:message|text|whatsapp|sms)\s*(?:[,:;]|\bsaying\b|\bthat says\b|\bthat\b|\bwith\b)?\s*(?<text>.*)$"""),
            r("""^(?:text|whatsapp|sms|message|dm) (?!back\b|me\b|from\b|him\b|her\b|them\b)(?<to>[a-z][a-z']{0,24})\s*(?:[,:;]|\bsaying\b|\bthat says\b|\bsays\b|\bthat\b|\bwith\b|\btelling (?:him|her|them)\b)?\s*(?<text>.*)$"""),
        )

        private val playQueryRx = listOf(
            r("""^(?:play|put on|queue|queue up|start|stream|blast|throw on)(?: for me| me)? (?<q>.+)$"""),
            r("""^(?:i (?:want|wanna|would like|'d like|feel like) to )?(?:listen to|hear|i want to hear|let me hear|i want to listen to|i wanna hear|i'd like to hear) (?<q>.+)$"""),
            r("""^(?:can i (?:get|have|hear)|let's (?:hear|listen to)|let's play|give me|gimme) (?<q>(?:some |a bit of |a little |the |something by |songs by|music by).+)$"""),
        )
        private val notQuery = setOf("it", "that", "this", "again", "it again", "that again", "back", "next", "previous", "last", "something else")
        private val queryNonMedia = r("""^(?:(?:some |a bit of |a little )?(?:quiet|silence|peace(?: and quiet)?)|(?:the )?(?:messages?|calls?|phone|call|texts?|notifications?|sound|volume|fine|nice|along|around|dead|dumb|games?|ball|football|cards|chess|tennis|golf|cricket|badminton|tricks?|pranks?|safe|hard|the fool|it (?:safe|cool|by ear)|with .*))$""")

        private val rules: List<(String, String, RouterContext) -> Pair<Intent, Float>?> = listOf(
            // Stopping the whole session comes first, so "stop driving mode" never reads as pause.
            { _, n, _ -> if (stopDrivingRx.matches(n)) hit(Intent.Stop, STRONG) else null },
            { _, n, _ -> if (helpRx.matches(n)) hit(Intent.Help, STRONG) else null },
            { _, n, _ -> if (timeRx.matches(n)) hit(Intent.WhatTime, STRONG) else null },
            // Calls before the generic media and message rules ("answer", "accept", "ignore").
            { _, n, c -> call(n, c) },
            { o, n, _ -> reply(o, n) },
            { o, n, _ -> sendMessage(o, n) },
            { _, n, c -> readMessages(n, c) },
            { _, n, c -> media(n, c) },
            { _, n, _ -> if (repeatRx.matches(n) && n !in vague) hit(Intent.Repeat, STRONG) else null },
            { o, n, _ -> playQuery(o, n) },
        )

        /** Bare phrases for "another song" that could also be an answer to a question: medium confidence, and only while music plays. */
        private val vagueElse = setOf("something else", "something different", "something new", "anything else", "another one", "different one", "change it up", "switch it up", "mix it up")

        /** Words that would be a plausible repeat request alone but are too vague to act on. */
        private val vague = setOf("what", "huh", "eh", "sorry", "again")

        private fun call(n: String, c: RouterContext): Pair<Intent, Float>? {
            val ringing = c.incomingCall != null
            // "Turn it off" is about the music when it plays and no call rings.
            if (!ringing && c.mediaPlaying && turnOffRx.matches(n)) return null
            if (answerStrongRx.matches(n)) return hit(Intent.AnswerCall, STRONG)
            if (rejectStrongRx.matches(n)) return hit(Intent.RejectCall, STRONG)
            if (answerRx.matches(n)) return hit(Intent.AnswerCall, if (ringing) STRONG else WEAK)
            if (rejectRx.matches(n)) return hit(Intent.RejectCall, if (ringing) STRONG else WEAK)
            return null
        }

        private fun reply(o: String, n: String): Pair<Intent, Float>? {
            if (replyBare.matches(n)) return hit(Intent.Reply(""), STRONG)
            replyToRx.matchEntire(o)?.let { m ->
                val to = m.groups["to"]!!.value
                val text = UtteranceText.payload(m.groups["text"]!!.value)
                val target = if (to.lowercase() in pronouns) null else UtteranceText.name(to)
                // "reply to Rahul" is fine; "reply to the message" has no named target.
                return hit(Intent.Reply(text, target), STRONG)
            }
            replyTextRx.matchEntire(o)?.let { m ->
                val text = UtteranceText.payload(m.groups["text"]!!.value)
                if (text.isNotEmpty()) return hit(Intent.Reply(text), STRONG)
            }
            // "tell him ..." and "tell Rahul ..." answer a message. "text Rahul ..." is a new message.
            tellRx.matchEntire(o)?.let { m ->
                val verb = o.substringBefore(' ').lowercase()
                if (verb == "tell" || verb == "let" || verb == "say") {
                    val to = m.groups["to"]!!.value
                    val text = UtteranceText.payload(m.groups["text"]!!.value)
                    if (text.isNotEmpty() && !(verb == "let" && !m.groups["mid"]?.value.orEmpty().contains("know"))) {
                        val target = if (to.lowercase() in pronouns) null else UtteranceText.name(to)
                        val confidence = if (target == null) STRONG else MEDIUM
                        return hit(Intent.Reply(text, target), confidence)
                    }
                }
                if ((verb == "text" || verb == "message") && m.groups["to"]!!.value.lowercase() in setOf("him", "her", "them")) {
                    val text = UtteranceText.payload(m.groups["text"]!!.value)
                    if (text.isNotEmpty()) return hit(Intent.Reply(text), STRONG)
                }
            }
            return null
        }

        private fun sendMessage(o: String, n: String): Pair<Intent, Float>? {
            if (n.startsWith("message from") || n.startsWith("messages from") || n.startsWith("text from")) return null
            for (rx in sendMsgPatterns) {
                val m = rx.matchEntire(o) ?: continue
                val to = m.groups["to"]!!.value.trim()
                if (to.lowercase() in pronouns || to.lowercase() in setOf("to", "from", "about", "of", "on", "in", "my", "new", "text", "message")) continue
                val text = UtteranceText.payload(m.groups["text"]?.value.orEmpty())
                return hit(Intent.SendMessage(UtteranceText.name(to), text), if (text.isEmpty()) MEDIUM else STRONG)
            }
            return null
        }

        private fun readMessages(n: String, c: RouterContext): Pair<Intent, Float>? {
            for (rx in readFromRx) {
                val m = rx.matchEntire(n) ?: continue
                val raw = (m.groups["name"] ?: m.groups["name2"])?.value?.trim().orEmpty()
                if (raw.isEmpty() || raw in pronouns || raw in setOf("he", "she", "they", "it", "that", "this", "the message", "my", "any", "anyone", "anybody", "nobody", "no one", "everyone", "everybody", "someone", "somebody", "who", "i", "you", "we", "all")) continue
                return hit(Intent.ReadMessages(UtteranceText.name(raw)), STRONG)
            }
            if (pingedRx.matches(n)) return hit(Intent.ReadMessages(), STRONG)
            if (readRx.matches(n)) {
                // "read it" and "read that" only mean messages when there is something to read.
                val deictic = n in setOf("read it", "read that", "read this", "read it out", "read it to me", "read that message", "read the message", "read it aloud", "read it out loud", "read them", "read them out", "read them to me", "read aloud", "read out loud", "read", "what", "messages", "message", "my message")
                val sure = c.unreadCount > 0 || c.lastMessageRead != null
                val confidence = if (deictic && !sure) WEAK else STRONG
                return hit(Intent.ReadMessages(), if (n == "read" || n == "message" || n == "messages") MEDIUM.coerceAtMost(confidence) else confidence)
            }
            return null
        }

        private fun media(n: String, c: RouterContext): Pair<Intent, Float>? {
            if (volumeUpRx.matches(n)) return hit(Intent.Volume(VolumeChange.UP), STRONG)
            if (volumeDownRx.matches(n)) return hit(Intent.Volume(VolumeChange.DOWN), STRONG)
            if (volumeUnmuteRx.matches(n)) return hit(Intent.Volume(VolumeChange.UNMUTE), STRONG)
            if (volumeMuteRx.matches(n)) return hit(Intent.Volume(VolumeChange.MUTE), STRONG)
            if (nextRx.matches(n)) return hit(Intent.MediaNext, STRONG)
            if (previousRx.matches(n)) return hit(Intent.MediaPrevious, if (n in setOf("back", "rewind")) MEDIUM else STRONG)
            if (pauseRx.matches(n) || pauseCasualRx.matches(n)) return hit(Intent.MediaPause, STRONG)
            // Heard on a phone for "pause music" and "stop music". Only while something plays, so they can do no more than pause.
            if (c.mediaPlaying && (n == "paul's music" || n == "top music")) return hit(Intent.MediaPause, MEDIUM)
            if (somethingElseRx.matches(n)) {
                // A bare "something else" could also answer a question ("what would you like to hear?"): only while music plays.
                if (n in vagueElse) return if (c.mediaPlaying) hit(Intent.MediaNext, MEDIUM) else null
                return hit(Intent.MediaNext, STRONG)
            }
            if (replayRx.matches(n)) return hit(Intent.MediaPrevious, STRONG)
            // These only mean the music when it is playing: "turn it off", "I'm sick of this".
            if (c.mediaPlaying && (turnOffRx.matches(n) || quietPleaseRx.matches(n))) return hit(Intent.MediaPause, MEDIUM)
            if (c.mediaPlaying && sickOfThisRx.matches(n)) return hit(Intent.MediaNext, MEDIUM)
            if (bareStopRx.matches(n)) return if (c.mediaPlaying) hit(Intent.MediaPause, MEDIUM) else null
            if (playRx.matches(n)) return hit(Intent.MediaPlay, if (n == "continue" || n == "go on" || n == "play again") MEDIUM else STRONG)
            return null
        }

        private fun playQuery(o: String, n: String): Pair<Intent, Float>? {
            for (rx in playQueryRx) {
                val m = rx.matchEntire(o) ?: rx.matchEntire(n) ?: continue
                var q = UtteranceText.payload(m.groups["q"]!!.value)
                q = q.replace(Regex("""\s+(?:please|for me|now|thanks|na|yaar|once)$""", RegexOption.IGNORE_CASE), "").trim().trimEnd('.', '!', '?').trim()
                val lowered = q.lowercase()
                if (q.isEmpty() || lowered in notQuery || queryNonMedia.matches(lowered)) return null
                if (lowered.startsWith("the next") || lowered.startsWith("the previous")) return null
                return hit(Intent.MediaPlayQuery(q), STRONG)
            }
            return null
        }
    }
}
