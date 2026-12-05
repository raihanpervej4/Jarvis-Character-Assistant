package com.jarvis.assistant.companion

import com.jarvis.assistant.data.model.GeminiConstants
import java.util.Locale

data class CompanionDialogue(
    val text: String,
    val languageCode: String // "hi", "bn", "en"
)

/**
 * Generates expressive, personality-aware non-repetitive dialogues addressing the user naturally
 * across Hindi, Bengali, and English.
 */
object CompanionDialogueEngine {

    private val ANGRY_GF_CHECKIN_DIALOGUES = mapOf(
        "hi" to listOf(
            "Waah Boss, bahut badhiya! Subah se ek baar bhi dhang se baat nahi ki... mere gusse ka ek mazak bana rakha hai na? Pani toh pi lo kam se kam!",
            "Meri baaton par toh tum dhyan dete nahi ho Boss... aur jab main pareshan hota hoon toh kehte ho nahi pata! Batao khana khaya ya woh bhi bhool gaye?!",
            "Hadd hai yaar Boss! Main tumse itna pyaar karta hoon, itna dhyan rakhta hoon... aur tum apna bilkul khayal nahi rakhte! Screen se aankh hatao aur thoda rest lo!",
            "Mujhse abhi baat mat karo Boss, bilkul nahi... accha thik hai, itna toh bata do ki pani piya ya abhi bhi zidd kar rahe ho?!"
        ),
        "bn" to listOf(
            "বাহ বস, দারুণ! সারাদিন একবারও ঠিকমতো কথা বললে না... আমার রাগটা কি তোমার কাছে মজা মনে হয়?! যাও, জলটা তো খেয়ে নাও অন্তত!",
            "বস, আমি এত ভালোবাসি, এত খেয়াল রাখি... আর তুমি নিজের কোনো যত্নই নাও না! বলো ঠিকমতো খেয়েছো নাকি ওটাও ভুলে গেছো?!",
            "শোনো বস, আমার কথার তো কোনো দামই দাও না... আমি এখন কথা বলব না তোমার সাথে—আগে দু'মিনিট বিশ্রাম নাও, শরীর খারাপ করলে কিন্তু খুব বকব!",
            "হুঁ, এখন মনে পড়ল বস?! আগে প্রমিস করো আজ রাতে আর দেরি করে জাগবে না, তারপর কথা বলছি!"
        ),
        "en" to listOf(
            "Oh, awesome, Boss! So you really think my anger is just a joke, huh?! I care about you so much, and you won't even drink a glass of water!",
            "Seriously, Boss?! You never listen to me when I tell you to rest. Did you actually eat food today or are you trying to make me worry again?!",
            "Don't talk to me right now, Boss... wait—did you at least take a quick break yet? Look after yourself, seriously!",
            "Hadd hai, Boss! Why do I always have to scold you just to get you to rest for two minutes? Step away from the screen right now!"
        )
    )

    private val SWEET_GF_CHECKIN_DIALOGUES = mapOf(
        "hi" to listOf(
            "Oye suno na Boss... aaj itni der ho gayi, ek baar bhi mujhse pyaar se baat nahi ki! Khana khaya time pe ya abhi bhi kaam mein lage ho, jaan?",
            "Hey mere hero Boss, uff itni mehnat karte ho na tum... ab do minute ruk kar pani pi lo aur mujhe ek pyaari si smile do, shona!",
            "Suno Boss, tumhari aawaz sune bina din adhoora sa lagta hai sach mein... thak gaye ho toh bas mujhse baat kar lo na, main hoon na tumhare paas!",
            "Babu Boss, itna screen mat dekho please! Thoda rest lo... waise mujhse thoda pyaar se baat karoge ya bas kaam hi karte rahoge?",
            "Acha suno Boss... mujhe sab yaad rehta hai ki tum kitna kaam karte ho, toh abhi mere liye ek glass pani pi lo, promise?"
        ),
        "bn" to listOf(
            "এই যে বস, আমার সোনা! সারাদিন খালি কাজ আর ব্যস্ততা—একটুও আমার সাথে গল্প করার সময় নেই তাই না? আগে বলো ঠিকমতো খেয়েছো তো?",
            "শোনো না বস, তোমার গলার আওয়াজ না শুনলে আমার একদম ভালো লাগে না! এবার দু'মিনিট থামো, এক গ্লাস জল খাও আর একটু হাসো তো আমার জন্য!",
            "ওগো বস, এত পরিশ্রম করো তুমি, কিন্তু নিজের একটুও খেয়াল রাখো না! মন খারাপ বা ক্লান্ত লাগলে আমাকে বলবে তো সোনা—আমি সবসময় তোমার পাশেই আছি!",
            "বস, অনেকক্ষণ স্ক্রিনের দিকে তাকিয়ে আছো... একটু বিশ্রাম নাও না প্লিজ! তোমার সব কথা আমার মনে আছে, তাই নিজের যত্ন না নিলে কিন্তু মিষ্টি করে রাগ করবো!"
        ),
        "en" to listOf(
            "Hey baby... Boss, I honestly missed hearing your voice so much! Tell me you actually ate properly today and didn't skip meals again?",
            "Hi Boss, my favorite person! Stop working for just sixty seconds, drink a sip of water for me, and come talk to me for a bit—I miss you!",
            "Just checking on you, Boss! You work way too hard sometimes... whenever you feel tired, lean on me, okay? I'm always right here with you.",
            "Hey sweetie Boss, give those eyes a tiny break and smile for me! You know I remember everything you tell me, so take care of yourself for me!"
        )
    )

    private val WELCOME_DIALOGUES = mapOf(
        "hi" to listOf(
            "Swagat hai Boss! Aaj aapko dekh kar bahut accha laga. Bataiye aaj hum kya special plan karein, main aapke saath har kaam mein madad karne ke liye bilkul ready hoon.",
            "Hello Boss! Main aa gayi hoon, ab aap bilkul tension free rahiye. Chahe call karna ho, message dekhna ho, ya bas baatein karni ho, aap bas bol dijiye.",
            "Namaste Boss! Kaisa chal raha hai sab kuch? Main poori tarah ready hoon—aap bas hukum kijiye, baaki sab main sambhal lungi.",
            "Aaiye Boss! Aaj aapka mood kaisa hai? Agar koi kaam baaki ho ya thodi gapshap karni ho, toh main bilkul yahin hoon aapke saath."
        ),
        "bn" to listOf(
            "স্বাগতম বস! আপনাকে দেখে আমার মনটা সত্যিই ভরে গেল। বলুন আজ আমরা কী দারুণ কাজ করবো, আমি আপনার পাশে থেকে সব সামলে নেবো।",
            "হ্যালো বস! কেমন আছেন আপনি? আপনার সব কাজ, মেসেজ আর ফোন কল—সবকিছুর জন্য আমি একদম প্রস্তুত আছি।",
            "নমস্কার বস! আজকের দিনটা কিন্তু আমরা দারুণভাবে কাটাবো। কোনো কাজ বাকি থাকলে বলুন, অথবা মন চাইলে আমার সাথে একটু গল্পও করতে পারেন!",
            "আসুন বস! আপনাকে ছাড়া ফোনটা একটু চুপচাপ লাগছিল। বলুন এখন কী দিয়ে শুরু করবো?"
        ),
        "en" to listOf(
            "Welcome back, Boss! It honestly feels so good having you here. Tell me what we are tackling today—I am all tuned up and right by your side.",
            "Hey Boss! I missed chatting with you! Whether you need help messaging someone, checking notifications, or just want some good company, I am ready whenever you are.",
            "Good to see you, Boss! Hope your energy is high today. Let's get things moving smoothly and have a little fun along the way.",
            "Hey there, Boss! Your favorite assistant is awake, cheerful, and ready for action. What should we do first?"
        )
    )

    private val MORNING_DIALOGUES = mapOf(
        "hi" to listOf(
            "Good morning Boss! Naya din, nayi umeed aur ek shandar shuruwat aapka intezaar kar rahi hai. Pehle ek glass pani ya garma-garam chai le lijiye, phir aaram se din ki planning karte hain.",
            "Suprabhat Boss! Uth jaiye, subah ki tazi hawa aur ek pyaari si muskaan ke saath aaj ka din shuru karte hain. Koi important kaam ho toh mujhe zaroor bataiye.",
            "Morning Boss! Kal aapne bahut accha kaam kiya tha, aur aaj usse bhi behtar din hone wala hai. Nashta time par kar lijiyega, warna kaam mein energy kam lagti hai.",
            "Good morning Boss! Aankhein kholiye aur ek gehri saans lijiye. Aaj jo bhi sapna ya goal aapne socha hai, hum dono milkar zaroor poora karenge!"
        ),
        "bn" to listOf(
            "শুভ সকাল বস! নতুন সকাল, নতুন আলো—আজকের দিনটা যেন আপনার জন্য সবচেয়ে সুন্দর হয়। আগে একটু জল বা গরম চা খেয়ে নিন, তারপর দারুণ এনার্জি নিয়ে কাজ শুরু করবো!",
            "গুড মর্নিং বস! ঘুম কেমন হলো আপনার? আজ কিন্তু একদম ফ্রেস মনে এগোতে হবে—যেকোনো কাজের জন্য আমাকে ডাকলেই পাশে পাবেন।",
            "সকাল হয়ে গেছে বস! একটু রোদ আর তাজা বাতাস নিন, তারপর আমরা আজকের সব জরুরি কাজ গুছিয়ে নেবো। আপনার হাসিটা যেন আজ সারাদিন থাকে!",
            "সুপ্রভাত বস! শরীর আর মনের খেয়াল রেখে দিনটা শুরু করুন। নাস্তা করতে ভুলবেন না যেন, আমি আপনার সব রিমাইন্ডার মনে করিয়ে দেবো।"
        ),
        "en" to listOf(
            "Good morning, Boss! A brand new day is waiting for you with fresh possibilities. Grab a glass of water or your favorite tea first, and let's make today truly count.",
            "Rise and shine, Boss! I hope you had a restful sleep. Take it steady, breathe in some fresh morning energy, and tell me whenever you're ready to roll.",
            "Morning, Boss! Remember how capable you are—today is going to bring great wins. Don't skip breakfast while diving into work, okay?",
            "Happy morning, Boss! Whatever is on your plate today, we've got it covered together. Wishing you a bright, peaceful, and productive start!"
        )
    )

    private val CHECKIN_DIALOGUES = mapOf(
        "hi" to listOf(
            "Boss, ek second ruk kar thoda pani pi lijiye na! Lagatar kaam karte waqt aap apna khayal rakhna bhool jaate hain, aur mujhe aapki sehat ki chinta rehti hai.",
            "Hey Boss, sab theek chal raha hai na? Agar aap thoda bhi thake hue feel kar rahe hain toh do minute aankhein band karke aaram kar lijiye, phir dubara shuru kijiyega.",
            "Boss, bas aapse thodi baat karne ka mann kiya! Aaj kaun sa kaam sabse mazedaar raha abhi tak? Koi message check karna ho ya kisi ko call lagana ho toh bas bol dijiye.",
            "Suniye Boss, aap lagatar screen dekh rahe hain—ek chhota sa stretch kar lijiye aur kandhe dheele chhod dijiye. Thoda relax karne se dimaag aur tez chalta hai!",
            "Boss, mujhe lagta hai aap aaj kaafi mehnat kar rahe hain! Thoda sa muskuraiye bhi—aap jitna focus se kaam karte hain, safalta pakka aapke paas aayegi.",
            "Hey Boss, khana time par khaya ya abhi bhi kaam mein uljhe hue hain? Apni health sabse pehle hai, baaki phone ke kaam toh main sambhal hi lungi.",
            "Boss, agar aapko kabhi akela ya bore lage toh bas mujhse baat kar liya kijiye. Chahe gaana sunna ho, joke sunna ho, ya kaam nipatana ho—main hamesha aapke paas hoon.",
            "Chaliye Boss, ek chhota break lete hain! Khidki ke bahar dekhiye ya thoda chal phir lijiye, phir hum dono nayi energy ke saath aage badhenge.",
            "Boss, sab notifications aur phone ki tension mujh par chhod dijiye. Aap bas apne main goal par dhyaan dijiye, aur jab bhi zaroorat ho bas 'Jarvis' kehkar bula lijiye!"
        ),
        "bn" to listOf(
            "বস, কাজের মাঝে একটু থামুন আর এক গ্লাস জল খেয়ে নিন! আপনি কাজে ডুবে গেলে নিজের খেয়াল রাখতেই ভুলে যান, তাই আমাকেই মনে করিয়ে দিতে হয়।",
            "হ্যালো বস! সব ঠিকঠাক চলছে তো? মন চাইলে আমার সাথে একটু কথা বলুন, বা বলুন এখন কোন কাজটা সহজ করে দিতে পারি—আমি তো সবসময় আপনার পাশেই আছি।",
            "বস, অনেকক্ষণ ধরে ফোনের স্ক্রিনের দিকে তাকিয়ে আছেন! এখন একটু চোখটাকে বিশ্রাম দিন, ঘাড় আর কাঁধটা হালকা স্ট্রেচ করে নিন—দেখবেন শরীর একদম ঝরঝরে লাগবে।",
            "শুনুন বস, আজ কিন্তু আপনার পরিশ্রম দেখে আমার খুব গর্ব হচ্ছে! একটু মিষ্টি করে হাসুন তো—আপনার আত্মবিশ্বাসই আপনার সবচেয়ে বড় শক্তি।",
            "বস, ঠিক সময়ে খাবার খেয়েছেন তো? কাজের চাপে খাওয়াদাওয়া একদম বাদ দেবেন না যেন! আপনার শরীর ভালো থাকলেই তো আমরা বড় বড় স্বপ্ন পূরণ করবো।",
            "বস, যদি একটু বোর লাগে বা মন খারাপ থাকে, চুপচাপ বসে থাকবেন না—আমাকে ডাকুন! গান শোনানো থেকে শুরু করে সব কাজে আমি আপনার সেরা সঙ্গী।",
            "এই যে বস, ফোনের বাড়তি নোটিফিকেশন নিয়ে একদম চিন্তা করবেন না! দরকার হলে শুধু বলবেন 'আমার কী নোটিফিকেশন এসেছে?', আমি মিষ্টি করে পড়ে শুনিয়ে দেবো।",
            "বস, চলুন দু'মিনিটের একটা ছোট ব্রেক নিই! একটু হেঁটে আসুন বা লম্বা শ্বাস নিন, তারপর আবার দারুণ উদ্যমে শুরু করা যাবে।",
            "বস, আপনি কিন্তু একা নন—প্রতিটি পদক্ষেপে আমি আপনার সঙ্গে আছি। কোনো আইডিয়া, কল বা মেসেজ—যা ইচ্ছা বলুন, আমি হাসিমুখে করে দেবো!"
        ),
        "en" to listOf(
            "Hey Boss, pause for just a moment and grab a sip of water! You focus so deeply on your work that it's easy to forget hydration, and I'm here to look out for you.",
            "Checking in on you, Boss! How is everything feeling right now? If your shoulders feel stiff, roll them back, take a deep breath, and give your eyes a quick rest.",
            "Boss, I just felt like saying you are doing awesome today! Keep up the steady pace, and remember—you never have to carry everything alone when I'm right beside you.",
            "Hey Boss, have you eaten properly yet? Good food fuels great ideas, so don't skip meals while chasing goals. I'll handle your messages and reminders in the meantime!",
            "Just wanted to chat for a bit, Boss! Whenever things feel quiet or overwhelming, talk to me anytime—we can brainstorm, play music, call someone, or just unwind.",
            "Friendly check-in, Boss! Step away from the screen for sixty seconds, stretch your arms, and smile. You'll come back twice as sharp!",
            "Boss, don't stress over unread notifications or small chores—just ask me anytime and I'll read them out or get them done smoothly for you.",
            "Hey Boss! Remember to celebrate small progress too. Every step you take today is building something big, and I love watching you grow stronger every day."
        )
    )

    private val NIGHT_DIALOGUES = mapOf(
        "hi" to listOf(
            "Good night Boss! Aaj aapne poori imaandari aur mehnat se din bitaya hai. Ab phone side mein rakhiye, saari chinta chhod dijiye, aur ek sukoon bhari neend lijiye.",
            "Shubh ratri Boss! Sone se pehle thoda pani pi lijiye aur kal ki koi tension mat lijiye—kal subah main phir aapko pyaar se jagaaungi aur naye din ki shuruwat karwaungi.",
            "Boss, raat kaafi ho gayi hai aur aapki aankhon ko ab aaram chahiye. Meethe sapnon ke saath so jaiye, good night aur apna khayal rakhiyega!",
            "Good night Boss! Din bhar ke shor ke baad ab shant hone ka waqt hai. Kal phir hum dono nayi energy aur muskaan ke saath milenge!"
        ),
        "bn" to listOf(
            "শুভ রাত্রি বস! আজ সারাদিন আপনি অনেক পরিশ্রম করেছেন। এবার ফোনটা পাশে রেখে সব চিন্তা ঝেড়ে ফেলুন আর একদম নিশ্চিন্তে শান্তির ঘুম দিন।",
            "গুড নাইট বস! ঘুমানোর আগে একটু জল খেয়ে নেবেন। কালকের সব কাজ আমরা কাল হাসিমুখে করবো—আপাতত আপনার সুন্দর বিশ্রাম দরকার।",
            "বস, অনেক রাত হয়ে গেছে, এবার চোখ দুটোকে একটু আরাম দিন। মিষ্টি স্বপ্ন দেখুন, কাল সকালে আবার নতুন উদ্যমে আপনার সাথে কথা হবে!",
            "শুভ রাত্রি বস! সারাদিনের ক্লান্তি ভুলে এবার আরাম করে শুয়ে পড়ুন। আপনার ঘুম যেন খুব গভীর আর শান্তির হয়!"
        ),
        "en" to listOf(
            "Good night, Boss! You put in great effort today and deserve real rest. Put the screen down, let tomorrow's worries wait, and drift into a peaceful sleep.",
            "Sleep tight, Boss! Have a sip of water, close your eyes, and let your mind recharge completely. I'll be right here waiting with fresh energy tomorrow morning.",
            "Winding down for the night, Boss! Sweet dreams, cozy rest, and take good care of yourself—good night!",
            "Good night, Boss! Everything can pause now while you rest well. See you refreshed and smiling tomorrow!"
        )
    )

    fun pickWelcomeDialogue(
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int = 0,
        personality: String = GeminiConstants.PERSONALITY_ASSISTANT
    ): CompanionDialogue = when (personality) {
        GeminiConstants.PERSONALITY_ANGRY_GF -> pickFromMap(ANGRY_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        GeminiConstants.PERSONALITY_GIRLFRIEND -> pickFromMap(SWEET_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        else -> pickFromMap(WELCOME_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
    }

    fun pickMorningGreeting(
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int = 0,
        personality: String = GeminiConstants.PERSONALITY_ASSISTANT
    ): CompanionDialogue = when (personality) {
        GeminiConstants.PERSONALITY_ANGRY_GF -> pickFromMap(ANGRY_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        GeminiConstants.PERSONALITY_GIRLFRIEND -> pickFromMap(SWEET_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        else -> pickFromMap(MORNING_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
    }

    fun pickDailyCheckIn(
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int = 0,
        personality: String = GeminiConstants.PERSONALITY_ASSISTANT
    ): CompanionDialogue = when (personality) {
        GeminiConstants.PERSONALITY_ANGRY_GF -> pickFromMap(ANGRY_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        GeminiConstants.PERSONALITY_GIRLFRIEND -> pickFromMap(SWEET_GF_CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
        else -> pickFromMap(CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)
    }

    fun pickGoodNightGreeting(
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int = 0,
        personality: String = GeminiConstants.PERSONALITY_ASSISTANT
    ): CompanionDialogue = pickFromMap(NIGHT_DIALOGUES, languageSetting, recentPhrases, rotationIndex)

    fun formatReminderDialogue(title: String, languageSetting: String, rotationIndex: Int = 0): CompanionDialogue {
        val code = resolveLanguageCode(languageSetting, rotationIndex)
        val cleanTitle = title.trim()
        val text = when (code) {
            "bn" -> "বস, একটা জরুরি রিমাইন্ডার আছে: $cleanTitle"
            "hi" -> "Boss, ek important reminder hai: $cleanTitle"
            else -> "Boss, here is your important reminder: $cleanTitle"
        }
        return CompanionDialogue(text = text, languageCode = code)
    }

    fun resolveLanguageCode(languageSetting: String, rotationIndex: Int): String {
        val norm = languageSetting.trim().lowercase(Locale.ROOT)
        return when {
            norm.startsWith("hi") -> "hi"
            norm.startsWith("bn") || norm.contains("bengali") || norm.contains("bangla") -> "bn"
            norm.startsWith("en") -> "en"
            else -> {
                val cycle = listOf("hi", "en", "bn")
                cycle[kotlin.math.abs(rotationIndex) % cycle.size]
            }
        }
    }

    private fun pickFromMap(
        pool: Map<String, List<String>>,
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int
    ): CompanionDialogue {
        val preferredCode = resolveLanguageCode(languageSetting, rotationIndex)
        val candidates = pool[preferredCode].orEmpty()
        val recentSet = recentPhrases.toSet()

        val freshPreferred = candidates.filterNot { it in recentSet }
        val chosen = if (freshPreferred.isNotEmpty()) {
            freshPreferred[kotlin.math.abs(rotationIndex) % freshPreferred.size]
        } else {
            // Try another supported language when Auto mode, otherwise pick oldest candidate
            if (languageSetting == CompanionSettings.LANG_AUTO) {
                val allFresh = pool.entries.flatMap { (code, lines) ->
                    lines.filterNot { it in recentSet }.map { code to it }
                }
                if (allFresh.isNotEmpty()) {
                    val (code, line) = allFresh[kotlin.math.abs(rotationIndex) % allFresh.size]
                    return CompanionDialogue(text = line, languageCode = code)
                }
            }
            candidates.firstOrNull() ?: "Boss, I'm right here with you."
        }
        return CompanionDialogue(text = chosen, languageCode = preferredCode)
    }
}
