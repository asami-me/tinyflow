// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

// TinyASR revision pinned in Models. Language tags come from the TZF headers.
// Multiple languages can reuse a single verified download.
private val packs = mapOf(
    "am" to ModelFile("am.tzf", 36730123, "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827"),
    "ar" to ModelFile("ar.tzf", 31288180, "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3"),
    "be" to ModelFile("be.tzf", 36771925, "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744"),
    "bg-sr-hr-bs-sl-mk" to ModelFile("bg-sr-hr-bs-sl-mk.tzf", 36792910, "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189"),
    "bn" to ModelFile("bn.tzf", 35834382, "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791"),
    "el" to ModelFile("el.tzf", 35845004, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361"),
    "en-es-it-pt" to ModelFile("en-es-it-pt.tzf", 32201841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
    "en-km" to ModelFile("en-km.tzf", 30127841, "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590"),
    "en-ru-uk" to ModelFile("en-ru-uk.tzf", 33400935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"),
    "fa" to ModelFile("fa.tzf", 35815690, "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f"),
    "fr-de" to ModelFile("fr-de.tzf", 32274593, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"),
    "gu-bn-pa-si-or-as" to ModelFile("gu-bn-pa-si-or-as.tzf", 38290793, "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d"),
    "he" to ModelFile("he.tzf", 37799563, "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365"),
    "hi-mr-ur" to ModelFile("hi-mr-ur.tzf", 31845582, "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed"),
    "hu-fi-et" to ModelFile("hu-fi-et.tzf", 37774766, "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353"),
    "id-ms" to ModelFile("id-ms.tzf", 31307736, "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac"),
    "ja" to ModelFile("ja.tzf", 38764152, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"),
    "ka-hy" to ModelFile("ka-hy.tzf", 36813389, "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b"),
    "kk-ky" to ModelFile("kk-ky.tzf", 37766858, "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12"),
    "ko" to ModelFile("ko.tzf", 37771646, "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0"),
    "ku" to ModelFile("ku.tzf", 36787158, "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8"),
    "lt-lv" to ModelFile("lt-lv.tzf", 36807639, "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991"),
    "mn" to ModelFile("mn.tzf", 36715471, "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295"),
    "my" to ModelFile("my.tzf", 35838550, "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce"),
    "nl-sv-no-da-is-af" to ModelFile("nl-sv-no-da-is-af.tzf", 38278216, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234"),
    "pl-cs-sk" to ModelFile("pl-cs-sk.tzf", 31813763, "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd"),
    "ro-sq" to ModelFile("ro-sq.tzf", 36809390, "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91"),
    "ta-te-kn-ml" to ModelFile("ta-te-kn-ml.tzf", 38749394, "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853"),
    "tg" to ModelFile("tg.tzf", 36742394, "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69"),
    "th-lo" to ModelFile("th-lo.tzf", 36804870, "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8"),
    "tk" to ModelFile("tk.tzf", 36778359, "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967"),
    "tr-az" to ModelFile("tr-az.tzf", 31313496, "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78"),
    "tt-ba" to ModelFile("tt-ba.tzf", 37754681, "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052"),
    "uz" to ModelFile("uz.tzf", 34192838, "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546"),
    "vi" to ModelFile("vi.tzf", 36794068, "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe"),
    "yue" to ModelFile("yue.tzf", 39728127, "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e"),
    "zh" to ModelFile("zh.tzf", 37248428, "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59")
)

internal enum class Language(val code: String, val label: String, pack: String) {
    AF("af", "Afrikaans", "nl-sv-no-da-is-af"),
    SQ("sq", "Albanian", "ro-sq"),
    AM("am", "Amharic", "am"),
    AR("ar", "Arabic", "ar"),
    AR_DZ("ar-DZ", "Arabic (Algeria)", "ar"),
    AR_EG("ar-EG", "Arabic (Egypt)", "ar"),
    AR_GULF("ar-Gulf", "Arabic (Gulf)", "ar"),
    AR_IQ("ar-IQ", "Arabic (Iraq)", "ar"),
    AR_LEVANTINE("ar-Levantine", "Arabic (Levantine)", "ar"),
    AR_LY("ar-LY", "Arabic (Libya)", "ar"),
    AR_MR("ar-MR", "Arabic (Mauritania)", "ar"),
    AR_MA("ar-MA", "Arabic (Morocco)", "ar"),
    AR_SD("ar-SD", "Arabic (Sudan)", "ar"),
    AR_TN("ar-TN", "Arabic (Tunisia)", "ar"),
    AR_YE("ar-YE", "Arabic (Yemen)", "ar"),
    HY("hy", "Armenian", "ka-hy"),
    AS("as", "Assamese", "gu-bn-pa-si-or-as"),
    AZ("az", "Azerbaijani", "tr-az"),
    BA("ba", "Bashkir", "tt-ba"),
    BE("be", "Belarusian", "be"),
    BN("bn", "Bengali", "bn"),
    BS("bs", "Bosnian", "bg-sr-hr-bs-sl-mk"),
    BG("bg", "Bulgarian", "bg-sr-hr-bs-sl-mk"),
    MY("my", "Burmese", "my"),
    YUE("yue", "Cantonese", "yue"),
    ZH_HANS("zh-Hans", "Chinese (Simplified)", "zh"),
    ZH_HANT("zh-Hant", "Chinese (Traditional)", "zh"),
    HR("hr", "Croatian", "bg-sr-hr-bs-sl-mk"),
    CS("cs", "Czech", "pl-cs-sk"),
    DA("da", "Danish", "nl-sv-no-da-is-af"),
    NL("nl", "Dutch", "nl-sv-no-da-is-af"),
    EN("en", "English", "en-ru-uk"),
    ET("et", "Estonian", "hu-fi-et"),
    FI("fi", "Finnish", "hu-fi-et"),
    FR("fr", "French", "fr-de"),
    KA("ka", "Georgian", "ka-hy"),
    DE("de", "German", "fr-de"),
    EL("el", "Greek", "el"),
    GU("gu", "Gujarati", "gu-bn-pa-si-or-as"),
    HE("he", "Hebrew", "he"),
    HI("hi", "Hindi", "hi-mr-ur"),
    HI_DEVA("hi-Deva", "Hindi (Devanagari)", "hi-mr-ur"),
    HU("hu", "Hungarian", "hu-fi-et"),
    IS("is", "Icelandic", "nl-sv-no-da-is-af"),
    ID("id", "Indonesian", "id-ms"),
    IT("it", "Italian", "en-es-it-pt"),
    JA_HIRA("ja-Hira", "Japanese (Hiragana)", "ja"),
    JA("ja", "Japanese (Kanji and Kana)", "ja"),
    JA_KANA("ja-Kana", "Japanese (Katakana)", "ja"),
    KN("kn", "Kannada", "ta-te-kn-ml"),
    KK("kk", "Kazakh", "kk-ky"),
    KM("km", "Khmer", "en-km"),
    KO("ko", "Korean", "ko"),
    KU_KURMANJI("ku-Kurmanji", "Kurdish (Kurmanji)", "ku"),
    KU_SORANI("ku-Sorani", "Kurdish (Sorani)", "ku"),
    KY("ky", "Kyrgyz", "kk-ky"),
    LO("lo", "Lao", "th-lo"),
    LV("lv", "Latvian", "lt-lv"),
    LT("lt", "Lithuanian", "lt-lv"),
    MK("mk", "Macedonian", "bg-sr-hr-bs-sl-mk"),
    MS("ms", "Malay", "id-ms"),
    ML("ml", "Malayalam", "ta-te-kn-ml"),
    MR("mr", "Marathi", "hi-mr-ur"),
    MR_DEVA("mr-Deva", "Marathi (Devanagari)", "hi-mr-ur"),
    MN("mn", "Mongolian", "mn"),
    NO_BOKMAL("no-Bokmål", "Norwegian (Bokmål)", "nl-sv-no-da-is-af"),
    NO_NYNORSK("no-Nynorsk", "Norwegian (Nynorsk)", "nl-sv-no-da-is-af"),
    OR("or", "Odia", "gu-bn-pa-si-or-as"),
    FA("fa", "Persian", "fa"),
    PL("pl", "Polish", "pl-cs-sk"),
    PT("pt", "Portuguese", "en-es-it-pt"),
    PA("pa", "Punjabi", "gu-bn-pa-si-or-as"),
    RO("ro", "Romanian", "ro-sq"),
    RU("ru", "Russian", "en-ru-uk"),
    SR("sr", "Serbian (Cyrillic)", "bg-sr-hr-bs-sl-mk"),
    SR_LATN("sr_latn", "Serbian (Latin)", "bg-sr-hr-bs-sl-mk"),
    SI("si", "Sinhala", "gu-bn-pa-si-or-as"),
    SK("sk", "Slovak", "pl-cs-sk"),
    SL("sl", "Slovenian", "bg-sr-hr-bs-sl-mk"),
    ES("es", "Spanish", "en-es-it-pt"),
    SV("sv", "Swedish", "nl-sv-no-da-is-af"),
    TG("tg", "Tajik", "tg"),
    TA("ta", "Tamil", "ta-te-kn-ml"),
    TT("tt", "Tatar", "tt-ba"),
    TE("te", "Telugu", "ta-te-kn-ml"),
    TH("th", "Thai", "th-lo"),
    TR("tr", "Turkish", "tr-az"),
    TK("tk", "Turkmen", "tk"),
    UK("uk", "Ukrainian", "en-ru-uk"),
    UR("ur", "Urdu", "hi-mr-ur"),
    UZ_CYRL("uz-Cyrl", "Uzbek (Cyrillic)", "uz"),
    UZ_LATN("uz-Latn", "Uzbek (Latin)", "uz"),
    UZ_LATIN_RUSSIAN("uz-Latin-Russian", "Uzbek (Mixed)", "uz"),
    VI("vi", "Vietnamese", "vi");

    val model = packs.getValue(pack)
    val nativeName: String by lazy {
        val locale = java.util.Locale.forLanguageTag(code.substringBefore('-').substringBefore('_'))
        locale.getDisplayLanguage(locale)
    }

    /** Acoustic identity used by TinyLID; Kurdish variants are distinct, other subtags share one base class. */
    val lidKey: String get() = when (this) {
        KU_KURMANJI, KU_SORANI -> code.lowercase()
        else -> code.substringBefore('-').substringBefore('_').lowercase()
    }

    /** Compact badge shown on the live caption when Auto-detect picks a language. */
    val badge: String get() = when (this) {
        KU_KURMANJI -> "KU-K"
        KU_SORANI -> "KU-S"
        else -> code.substringBefore('-').substringBefore('_').uppercase()
    }

    /** Conservative hesitation filler list targets English and Arabic only. */
    val supportsFillerRemoval: Boolean get() {
        val base = code.substringBefore('-').substringBefore('_').lowercase()
        return base == "en" || base == "ar"
    }

    fun matches(query: String): Boolean {
        val q = query.trim()
        return label.contains(q, true) || code.equals(q, true) || nativeName.contains(q, true)
    }
}
