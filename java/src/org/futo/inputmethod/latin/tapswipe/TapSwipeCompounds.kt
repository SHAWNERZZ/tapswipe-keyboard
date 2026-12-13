package org.futo.inputmethod.latin.tapswipe

/**
 * Closed compounds: words that are also two words run together ("anything" = "any" + "thing").
 * Typed spaceless with two strokes or more, they read as the two words as easily as the one. The
 * spaceless scorer favours the joined word by these lists. See docs/decisions.md, 2026-12-12.
 */
object TapSwipeCompounds {
    /** The split is near-never right in modern English. A large bonus. */
    @JvmField val ALWAYS = setOf(
        "anything", "everything", "nothing", "something",
        "anybody", "everybody", "nobody", "somebody", "someone",
        "anywhere", "everywhere", "nowhere", "somewhere", "somehow", "somewhat",
        "myself", "yourself", "himself", "herself", "itself", "ourselves", "themselves",
        "however", "whenever", "wherever", "whoever", "whichever",
        "without", "within", "throughout", "therefore", "otherwise", "whereas", "nearby",
        "because", "become", "became", "before", "beside", "beyond",
        "today", "tonight", "tomorrow", "together",
        "inside", "outside", "upstairs", "downstairs", "understand", "meanwhile", "nevertheless",
        "forever", "indeed", "instead", "again", "ahead", "about", "across", "alone", "another",
        "island", "income", "goodbye", "breakfast",
        "weekend", "afternoon", "birthday", "bedroom", "bathroom", "classroom", "airport",
        "downtown", "online", "website", "football", "baseball", "basketball", "homework",
        "password", "keyboard", "notebook", "bootleg", "sunlight", "newspaper", "headache",
        "earthquake", "rainbow", "grandmother", "grandfather", "grandson", "granddaughter",
    )

    /**
     * Usually joined, but the split is real English too ("any more questions", "log in to",
     * "every one of them"). A smaller bonus, so the next word can still split them.
     */
    @JvmField val USUALLY = setOf(
        "anymore", "anyway", "anyone", "everyone", "into", "onto", "cannot", "whatever", "sometimes",
        "already", "altogether", "overall", "insight", "often", "ago",
    )

    // Left out: both forms are common, so the language model and the next word decide, and the
    // strip offers the join. maybe / may be, everyday / every day, sometime / some time,
    // anytime / any time, away / a way, along / a long, apart / a part, upon / up on,
    // belong / be long, below / be low, workout / work out,
    // setup / set up, pickup / pick up, meat / me at.
}
