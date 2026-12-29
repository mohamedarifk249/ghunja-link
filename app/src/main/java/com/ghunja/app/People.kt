package com.ghunja.app

/**
 * This app was made by one person for another. When either of them holds the phone it knows, and speaks accordingly:
 * her side of every sentence is written in the feminine, and blue is hers on both phones.
 * Anybody else can still type a name and use it.
 */
object Us {
    const val HER = "رحو"
    const val HIM = "محمد"
}

/** Words for whoever holds this phone. */
fun me(him: String, her: String): String = if (Core.ui.value.name == Us.HER) her else him

/** Words about the other one. */
fun them(him: String, her: String): String = Core.ui.value.let { u ->
    if (u.other?.name == Us.HER || (u.other == null && u.name == Us.HIM)) her else him
}

/** Which seat is blue. Hers, wherever she sits; otherwise the one who opened the session. */
fun Ui.blueSlot(): Int {
    val mine = sess?.slot ?: 0
    fun of(slot: Int) = snap?.member(slot)?.name ?: name.takeIf { slot == mine }
    return when {
        of(0) == Us.HER || of(1) == Us.HIM -> 0
        of(1) == Us.HER || of(0) == Us.HIM -> 1
        else -> 0
    }
}

/** The same rule for a name on its own, outside a session. */
fun isBlue(name: String) = name != Us.HIM

/** Small talk for the waiting moments. */
object Lines {
    private val herHello = listOf("القهوة جاهزة؟", "إندومي وفلم الليلة؟", "نحضر شنو الليلة؟", "${Us.HIM} حاجز ليك مكانك")
    private val hisHello = listOf("نحضر شنو الليلة؟", "${Us.HER} بتحب القهوة، ما تنسى", "جهّز الإندومي", "مكانك جنب ${Us.HER} محفوظ")
    private val load = listOf("القهوة بتبرد والفيديو بيحمّل", "الإندومي بياخد 3 دقايق، دا أسرع", "ثانية وبنبدا")

    private fun <T> List<T>.pick(seed: Long) = this[(seed.mod(size.toLong())).toInt()]
    fun hello(name: String, seed: Long) = when (name) {
        Us.HER -> herHello.pick(seed)
        Us.HIM -> hisHello.pick(seed)
        else -> "نحضر شنو الليلة؟"
    }
    fun loading(seed: Long) = load.pick(seed)
}
