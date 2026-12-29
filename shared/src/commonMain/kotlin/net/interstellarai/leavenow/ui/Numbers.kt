package net.interstellarai.leavenow.ui

/**
 * As the phone's language writes it. The texts of Compose do not, so every number that a page passes to one goes through
 * this.
 */
expect fun written(number: Long): String

fun written(number: Int): String = written(number.toLong())

/** With one decimal. */
expect fun written(number: Double): String
