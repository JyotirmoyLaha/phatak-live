package com.phataklive.ui

/** All UI text in English, Hindi and Bengali; the user switches with EN / हि / বা (first launch follows the phone language). */
class Strings(lang: String) {
    private val i = when (lang) { "Hindi" -> 1; "Bengali" -> 2; else -> 0 }
    private fun t(en: String, hi: String, bn: String) = listOf(en, hi, bn)[i]

    // navigation
    val tabNearby = t("Nearby", "आसपास", "কাছাকাছি")
    val tabSearch = t("Find gate", "फाटक खोजें", "গেট খুঁজুন")
    val tabTrains = t("Trains", "ट्रेनें", "ট্রেন")

    // onboarding / permission
    val heroTitle = t("Know before you reach the phatak", "फाटक पहुँचने से पहले जानें", "ফাটকে পৌঁছানোর আগেই জানুন")
    val heroSub = t("Live open/closed status of railway gates around you, with the train that is coming and how late it is.",
        "आपके आस-पास के रेल फाटक खुले हैं या बंद, कौन सी ट्रेन आ रही है और कितनी लेट है: सब लाइव।",
        "আপনার আশেপাশের রেল গেট খোলা না বন্ধ, কোন ট্রেন আসছে আর কত দেরিতে: সব লাইভ।")
    val feat1 = t("Gates within 10–20 km, open or closed right now", "10–20 km के अंदर फाटक, अभी खुले या बंद", "10–20 km-এর মধ্যে গেট, এখন খোলা না বন্ধ")
    val feat2 = t("Exact closing and reopening time", "बंद होने और खुलने का सही समय", "বন্ধ ও খোলার সঠিক সময়")
    val feat3 = t("Live train delays, verified online", "ट्रेन की लाइव देरी, ऑनलाइन जाँची हुई", "ট্রেনের লাইভ দেরি, অনলাইনে যাচাই করা")
    val allowLocation = t("Allow location", "लोकेशन की अनुमति दें", "লোকেশনের অনুমতি দিন")
    val locationWhy = t("Only used to look up gates and stations near you on the map service. We never receive or keep it.",
        "सिर्फ़ मैप सेवा पर आपके पास के फाटक और स्टेशन खोजने के लिए। यह हमें कभी नहीं मिलती।",
        "শুধু ম্যাপ সেবায় আপনার কাছের গেট আর স্টেশন খুঁজতে ব্যবহার হয়। এটি আমরা কখনও পাই না।")
    val deniedTitle = t("Location is needed", "लोकेशन ज़रूरी है", "লোকেশন দরকার")
    val deniedBody = t("Without your location Phatak Live can't know which gates are near you. You can still search a gate or a train by name.",
        "लोकेशन के बिना Phatak Live नहीं जान सकता कि आपके पास कौन से फाटक हैं। आप फिर भी नाम से फाटक या ट्रेन खोज सकते हैं।",
        "লোকেশন ছাড়া Phatak Live জানতে পারবে না আপনার কাছে কোন গেট আছে। তবুও নাম দিয়ে গেট বা ট্রেন খুঁজতে পারবেন।")
    val blockedBody = t("Location permission is turned off for Phatak Live. Turn it on in Settings → Permissions → Location.",
        "Phatak Live के लिए लोकेशन की अनुमति बंद है। Settings → Permissions → Location में चालू करें।",
        "Phatak Live-এর লোকেশন অনুমতি বন্ধ আছে। Settings → Permissions → Location-এ চালু করুন।")
    val openSettings = t("Open Settings", "सेटिंग्स खोलें", "সেটিংস খুলুন")
    val tryAgain = t("Try again", "फिर से कोशिश करें", "আবার চেষ্টা করুন")
    val continueWithout = t("Continue without location", "लोकेशन के बिना जारी रखें", "লোকেশন ছাড়া চালিয়ে যান")
    val gpsOff = t("Location (GPS) is off", "लोकेशन (GPS) बंद है", "লোকেশন (GPS) বন্ধ")
    val gpsOffBody = t("Turn it on to see gates near you.", "पास के फाटक देखने के लिए इसे चालू करें।", "কাছের গেট দেখতে এটি চালু করুন।")
    val noFix = t("Your phone could not find its location. Move near a window or outside, then pull down to try again.",
        "फ़ोन अपनी लोकेशन नहीं ढूंढ पाया। खिड़की के पास या बाहर जाएँ, फिर नीचे खींचकर दोबारा कोशिश करें।",
        "ফোন নিজের লোকেশন খুঁজে পায়নি। জানালার কাছে বা বাইরে যান, তারপর নিচে টেনে আবার চেষ্টা করুন।")
    val turnOn = t("Turn on", "चालू करें", "চালু করুন")

    // header / status
    val locating = t("Finding your location…", "आपकी लोकेशन ढूंढ रहे हैं…", "আপনার লোকেশন খোঁজা হচ্ছে…")
    val updated = t("Updated", "अपडेट", "আপডেট")
    val offline = t("You're offline: times are from the timetable and not live-verified.",
        "आप ऑफ़लाइन हैं: समय टाइमटेबल से है, लाइव जाँचा नहीं गया।", "আপনি অফলাইন: সময় টাইমটেবিল থেকে, লাইভ যাচাই নয়।")
    val gatesNear = t("Rail gates near you", "आपके पास के रेल फाटक", "আপনার কাছের রেল গেট")
    val searching = t("Searching…", "खोज रहे हैं…", "খোঁজা হচ্ছে…")
    val noGates = t("No rail gate found on the map in this radius. Try 20 km or search a gate by name.",
        "इस दायरे में नक्शे पर कोई रेल फाटक नहीं मिला। 20 km चुनें या नाम से खोजें।",
        "এই দূরত্বে ম্যাপে কোনো রেল গেট পাওয়া যায়নি। 20 km বেছে নিন বা নাম দিয়ে খুঁজুন।")
    val gatesUnsearched = t("The map could not be searched for gates right now. Check your internet and pull down to try again.",
        "अभी नक्शे पर फाटक नहीं खोजे जा सके। इंटरनेट जाँचें और नीचे खींचकर दोबारा कोशिश करें।",
        "এখন ম্যাপে গেট খোঁজা যায়নি। ইন্টারনেট দেখে নিচে টেনে আবার চেষ্টা করুন।")
    val wentWrong = t("Something went wrong. Pull down to try again.", "कुछ गड़बड़ हुई। नीचे खींचकर दोबारा कोशिश करें।",
        "কিছু একটা সমস্যা হয়েছে। নিচে টেনে আবার চেষ্টা করুন।")
    val noApp = t("No app on this phone can open this.", "इस फ़ोन में इसे खोलने वाला कोई ऐप नहीं है।", "এই ফোনে এটি খোলার মতো কোনো অ্যাপ নেই।")
    val stations = t("Nearest stations", "नज़दीकी स्टेशन", "কাছের স্টেশন")
    val opensIn = t("Opens in", "खुलेगा", "খুলবে")
    val closesIn = t("Closes in", "बंद होगा", "বন্ধ হবে")
    val min = t("min", "मिनट में", "মিনিটে")
    val clearFor = t("No passenger train for 3 hours", "3 घंटे तक कोई यात्री ट्रेन नहीं", "৩ ঘণ্টা কোনো যাত্রী ট্রেন নেই")
    val goodsNote = t("Goods trains have no timetable and are not shown. The gate can close at other times too.",
        "मालगाड़ियों का कोई टाइमटेबल नहीं होता, वे यहाँ नहीं दिखतीं। फाटक दूसरे समय भी बंद हो सकता है।",
        "মালগাড়ির কোনো টাইমটেবিল নেই, তাই এখানে দেখানো হয় না। গেট অন্য সময়েও বন্ধ হতে পারে।")
    val open = t("OPEN", "खुला", "খোলা")
    val closed = t("CLOSED", "बंद", "বন্ধ")
    val closingSoon = t("CLOSING SOON", "जल्द बंद", "শীঘ্রই বন্ধ")
    val maybeClosed = t("MAY BE CLOSED", "बंद हो सकता है", "বন্ধ থাকতে পারে")
    val busyLine = t("Busy line: opens only briefly between trains", "व्यस्त लाइन: ट्रेनों के बीच थोड़ी देर ही खुलता है", "ব্যস্ত লাইন: ট্রেনের ফাঁকে অল্প সময় খোলে")
    val unknown = t("NOT KNOWN", "पता नहीं", "জানা নেই")
    val unknownBody = t("No train times for this gate", "इस फाटक के लिए ट्रेन का समय नहीं है", "এই গেটের জন্য ট্রেনের সময় নেই")
    val live = t("LIVE", "लाइव", "লাইভ")
    val scheduled = t("TIMETABLE", "टाइमटेबल", "টাইমটেবিল")
    val closes = t("Closes", "बंद", "বন্ধ")
    val reopens = t("Reopens", "खुलेगा", "খুলবে")
    val navigate = t("Directions", "रास्ता", "পথ")
    val near = t("near", "पास", "কাছে")
    val noTrain3h = t("No train in the next 3 hours.", "अगले 3 घंटे में कोई ट्रेन नहीं।", "পরের ৩ ঘণ্টায় কোনো ট্রেন নেই।")
    val liveData = t("Live", "लाइव", "লাইভ")
    val timetableOnly = t("Timetable", "टाइमटेबल", "টাইমটেবিল")
    val noStop = t("no stop", "रुकती नहीं", "থামে না")
    val onTime = t("on time", "समय पर", "সময়মতো")
    val late = t("late", "लेट", "দেরি")
    val more = t("more", "और", "আরও")

    // search
    val searchGateTitle = t("Find a rail gate", "रेल फाटक खोजें", "রেল গেট খুঁজুন")
    val searchGateSub = t("Any gate in India: type a gate, town or station name in English, हिन्दी or বাংলা. Small spelling mistakes are fine.",
        "भारत का कोई भी फाटक: फाटक, शहर या स्टेशन का नाम English, हिन्दी या বাংলা में लिखें। छोटी स्पेलिंग गलती चलेगी।",
        "ভারতের যেকোনো গেট: গেট, শহর বা স্টেশনের নাম English, हिन्दी বা বাংলায় লিখুন। ছোটখাটো বানান ভুল চলবে।")
    fun gatesNearStation(st: String) = t("Gates near $st station", "$st स्टेशन के पास के फाटक", "$st স্টেশনের কাছের গেট")
    val gateHint = t("e.g. LC gate 24, or a town name", "जैसे LC गेट 24, या शहर का नाम", "যেমন LC গেট 24, বা শহরের নাম")
    val trainTitle = t("Live train status", "लाइव ट्रेन स्थिति", "লাইভ ট্রেনের অবস্থা")
    val trainSub = t("Train number gives the exact match; names work too.", "ट्रेन नंबर से सबसे सही नतीजा; नाम भी चलेगा।", "ট্রেন নম্বরে সবচেয়ে সঠিক ফল; নামও চলবে।")
    val trainHint = t("Train number or name, e.g. 12301", "ट्रेन नंबर या नाम, जैसे 12301", "ট্রেন নম্বর বা নাম, যেমন 12301")
    val go = t("Search", "खोजें", "খুঁজুন")
    val clear = t("Clear", "हटाएँ", "মুছুন")
    val didYouMean = t("Not an exact match. Did you mean:", "पूरा मेल नहीं मिला। क्या आपका मतलब:", "পুরো মিল পাওয়া যায়নি। আপনি কি বোঝাতে চেয়েছেন:")
    val nextStops = t("Next stops", "अगले स्टेशन", "পরের স্টেশন")
    val lastSeen = t("Last seen near", "आखिरी बार देखी गई", "শেষ দেখা গেছে")

    // problems (shown in the selected language)
    val noInternet = t("Could not search. Check your internet and try again.", "खोज नहीं हो पाई। इंटरनेट जाँचें और फिर कोशिश करें।",
        "খোঁজা যায়নি। ইন্টারনেট দেখে আবার চেষ্টা করুন।")
    fun noGateFound(q: String) = t("No rail gate found for “$q”. Try a nearby town or station name.",
        "“$q” के लिए कोई रेल फाटक नहीं मिला। पास के शहर या स्टेशन का नाम लिखें।",
        "“$q”-এর জন্য কোনো রেল গেট পাওয়া যায়নি। কাছের শহর বা স্টেশনের নাম লিখুন।")
    val notRunning = t("This train has no running days in the timetable now.", "टाइमटेबल में अभी इस ट्रेन के चलने के दिन नहीं हैं।",
        "টাইমটেবিলে এখন এই ট্রেনের চলার দিন নেই।")
    fun noTrainFound(q: String) = t("No train found for “$q”. Try the 5-digit train number.",
        "“$q” के लिए कोई ट्रेन नहीं मिली। 5 अंकों का ट्रेन नंबर लिखें।",
        "“$q”-এর জন্য কোনো ট্রেন পাওয়া যায়নি। ৫ অঙ্কের ট্রেন নম্বর লিখুন।")
    val language = t("Language", "भाषा", "ভাষা")

    // app update
    val updateTitle = t("Software Update", "सॉफ़्टवेयर अपडेट", "সফটওয়্যার আপডেট")
    fun updateAvailable(v: String) = t("Phatak Live $v is available to download.", "Phatak Live $v डाउनलोड के लिए उपलब्ध है।",
        "Phatak Live $v ডাউনলোডের জন্য উপলব্ধ।")
    val whatsNew = t("WHAT'S NEW", "नया क्या है", "নতুন কী আছে")
    val downloadNow = t("Download Now", "अभी डाउनलोड करें", "এখনই ডাউনলোড করুন")
    val downloadingUpdate = t("Downloading…", "डाउनलोड हो रहा है…", "ডাউনলোড হচ্ছে…")
    val installNow = t("Install Now", "अभी इंस्टॉल करें", "এখনই ইনস্টল করুন")
    val remindLater = t("Remind Me Later", "बाद में याद दिलाएँ", "পরে মনে করিয়ে দিন")
    val openReleasePage = t("Open Download Page", "डाउनलोड पेज खोलें", "ডাউনলোড পেজ খুলুন")
    val updateFailed = t("Download failed. Check your internet and try again.", "डाउनलोड नहीं हुआ। इंटरनेट जाँचें और फिर कोशिश करें।",
        "ডাউনলোড হয়নি। ইন্টারনেট দেখে আবার চেষ্টা করুন।")
    val allowInstall = t("Allow “Install unknown apps” for Phatak Live, then come back and tap Install Now.",
        "Phatak Live के लिए “Install unknown apps” चालू करें, फिर वापस आकर Install Now दबाएँ।",
        "Phatak Live-এর জন্য “Install unknown apps” চালু করুন, তারপর ফিরে এসে Install Now চাপুন।")
    val cancel = t("Cancel", "रद्द करें", "বাতিল")

    // plain-language bits
    /** "4 min" / "2 h 39 min" */
    fun duration(m: Int) = if (m < 60) t("$m min", "$m मिनट में", "$m মিনিটে")
        else if (m % 60 == 0) t("${m / 60} h", "${m / 60} घंटे में", "${m / 60} ঘণ্টায়")
        else t("${m / 60} h ${m % 60} min", "${m / 60} घंटे ${m % 60} मिनट में", "${m / 60} ঘণ্টা ${m % 60} মিনিটে")
    // live train approaching a gate
    fun trainAt(no: String, place: String) = t("$no is at $place", "$no अभी $place पर", "$no এখন $place-এ")
    fun trainNear(no: String, place: String) = t("$no is near $place", "$no $place के पास", "$no $place-এর কাছে")
    fun kmAway(km: String) = t("$km km away", "$km km दूर", "$km km দূরে")
    fun reachesGateIn(m: Int) = if (m <= 0) t("at the gate now", "अभी फाटक पर", "এখন গেটে")
        else t("reaches the gate in about $m min", "करीब $m मिनट में फाटक पर", "প্রায় $m মিনিটে গেটে পৌঁছাবে")
    fun seenAgo(m: Int) = if (m <= 0) t("seen just now", "अभी देखी गई", "এইমাত্র দেখা")
        else t("seen $m min ago", "$m मिनट पहले देखी गई", "$m মিনিট আগে দেখা")
    fun delayed(m: Int) = t("Delayed $m min", "$m मिनट लेट", "$m মিনিট দেরি")
    fun accuracy(m: Int) = if (m <= 100) t("accurate to $m m", "$m मीटर तक सटीक", "$m মিটার পর্যন্ত নির্ভুল")
        else t("approximate location", "अनुमानित लोकेशन", "আনুমানিক লোকেশন")

    // settings panel
    val settings = t("Settings", "सेटिंग्स", "সেটিংস")
    val theme = t("Theme", "थीम", "থিম")
    val themeAuto = t("Auto", "ऑटो", "অটো")
    val themeLight = t("Light", "लाइट", "লাইট")
    val themeDark = t("Dark", "डार्क", "ডার্ক")
    val themeHint = t("Auto follows your phone's light or dark setting.", "ऑटो आपके फ़ोन की लाइट या डार्क सेटिंग के हिसाब से चलता है।",
        "অটো আপনার ফোনের লাইট বা ডার্ক সেটিং মেনে চলে।")
    val radius = t("Search radius", "खोज का दायरा", "খোঁজার পরিধি")
    val radiusHint = t("How far around you to look for rail gates and stations.", "आपके आसपास कितनी दूरी तक रेल फाटक और स्टेशन खोजें।",
        "আপনার চারপাশে কত দূর পর্যন্ত রেল গেট আর স্টেশন খুঁজবে।")
    val radiusCustom = t("Custom", "अपना", "নিজের মতো")
    val radiusCustomHint = t("Distance, 1 to 100", "दूरी, 1 से 100", "দূরত্ব, ১ থেকে ১০০")
    val apply = t("Apply", "लागू करें", "প্রয়োগ")
    val radiusTooBig = t("Phatak Live can scan up to 100 km around you. For a specific town or station farther away, search it in Find gate.",
        "Phatak Live आपके आसपास 100 km तक ही खोज सकता है। दूर के किसी खास शहर या स्टेशन के लिए उसे \"फाटक खोजें\" में खोजें।",
        "Phatak Live আপনার চারপাশে ১০০ km পর্যন্ত খুঁজতে পারে। দূরের নির্দিষ্ট কোনো শহর বা স্টেশনের জন্য \"গেট খুঁজুন\"-এ খুঁজুন।")
    val radiusTooSmall = t("Enter a distance from 1 to 100 km.", "1 से 100 km के बीच की दूरी लिखें।", "১ থেকে ১০০ km-এর মধ্যে দূরত্ব লিখুন।")
    val done = t("Done", "ठीक है", "ঠিক আছে")

    // info box
    val infoTitle = t("How gate times work", "फाटक का समय कैसे पता चलता है", "গেটের সময় কীভাবে জানা যায়")
    val info1 = t("A gate closes when the station master sends the train towards it, usually as the train leaves the station before the gate: about 4 to 10 minutes before it arrives. It opens about 3 minutes after the whole train has passed, if no other train is coming.",
        "स्टेशन मास्टर जब ट्रेन को फाटक की ओर भेजते हैं, तब फाटक बंद होता है, आमतौर पर जब ट्रेन फाटक से पहले वाले स्टेशन से निकलती है: ट्रेन आने से करीब 4 से 10 मिनट पहले। पूरी ट्रेन निकलने के करीब 3 मिनट बाद फाटक खुलता है, अगर कोई दूसरी ट्रेन न आ रही हो।",
        "স্টেশন মাস্টার যখন ট্রেনকে গেটের দিকে পাঠান, তখন গেট বন্ধ হয়, সাধারণত ট্রেন গেটের আগের স্টেশন ছাড়ার সময়: ট্রেন আসার প্রায় ৪ থেকে ১০ মিনিট আগে। পুরো ট্রেন চলে যাওয়ার প্রায় ৩ মিনিট পরে গেট খোলে, যদি অন্য কোনো ট্রেন না আসে।")
    val info2 = t("LIVE means the time is checked with the train's live running. TIMETABLE means the normal schedule; it can change if the train is late, so a gate due to close only by the timetable shows MAY BE CLOSED.",
        "लाइव = ट्रेन की लाइव स्थिति से जाँचा गया समय। टाइमटेबल = सामान्य समय, ट्रेन लेट हो तो बदल सकता है; इसलिए सिर्फ टाइमटेबल के हिसाब से बंद होने वाला फाटक \"बंद हो सकता है\" दिखाता है।",
        "লাইভ = ট্রেনের লাইভ অবস্থা দেখে যাচাই করা সময়। টাইমটেবিল = সাধারণ সময়, ট্রেন দেরি করলে বদলাতে পারে; তাই শুধু টাইমটেবিল অনুযায়ী বন্ধ হওয়া গেট \"বন্ধ থাকতে পারে\" দেখায়।")
    val info3 = t("These are estimates, and goods trains are not shown, so a gate can also close for them. Always follow the gate, the signals and the gateman.",
        "ये अनुमानित समय हैं। मालगाड़ियाँ इसमें नहीं दिखतीं, उनके लिए भी फाटक बंद हो सकता है। हमेशा फाटक, सिग्नल और गेटमैन की बात मानें।",
        "এগুলো আনুমানিক সময়। মালগাড়ি এখানে দেখানো হয় না, তাদের জন্যও গেট বন্ধ হতে পারে। সবসময় গেট, সিগন্যাল আর গেটম্যানের কথা মানুন।")
}
