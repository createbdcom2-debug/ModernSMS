package com.tigerworkshop.sms2telegram.data

object PinCode {
    const val LENGTH = 6

    fun isValid(value: String): Boolean =
        value.length == LENGTH && value.all { it in '0'..'9' }
}
