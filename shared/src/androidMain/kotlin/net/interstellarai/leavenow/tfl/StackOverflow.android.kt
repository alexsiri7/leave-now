package net.interstellarai.leavenow.tfl

actual fun Throwable.isStackOverflow() = this is StackOverflowError
