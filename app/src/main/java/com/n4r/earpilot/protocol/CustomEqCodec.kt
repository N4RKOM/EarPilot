package com.n4r.earpilot.protocol

enum class CustomEqAction(val rawValue: Int) {
    ADD(1),
    MODIFY(2),
    DELETE(3),
}

/** Encoder matched to the original TL command 0x0418 implementation. */
object CustomEqCodec {
    fun encode(action: CustomEqAction, profile: CustomEqProfile): ByteArray {
        require(profile.valid) { "Некорректный пользовательский эквалайзер" }
        require(profile.eqId in 0..0xFF) { "Идентификатор эквалайзера вне диапазона" }
        val name = profile.name.toByteArray(Charsets.UTF_8)
        require(name.size in 1..0xFF) { "Название эквалайзера слишком длинное" }
        require(profile.frequencies.size <= 0xFF) { "Слишком много полос эквалайзера" }
        require(profile.frequencies.all { it in 0..0xFFFF }) { "Частота эквалайзера вне диапазона" }

        return buildList {
            add(action.rawValue.toByte())
            add(profile.minValue.toByte())
            add(profile.maxValue.toByte())
            add(profile.eqId.toByte())
            add(name.size.toByte())
            addAll(name.toList())
            add(profile.frequencies.size.toByte())
            profile.frequencies.zip(profile.gains).forEach { (frequency, gain) ->
                add(frequency.toByte())
                add((frequency ushr 8).toByte())
                add(gain.toByte())
            }
        }.toByteArray()
    }
}
