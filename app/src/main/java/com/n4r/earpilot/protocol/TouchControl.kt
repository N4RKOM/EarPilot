package com.n4r.earpilot.protocol

data class TouchAssignment(
    val deviceType: Int,
    val button: Int,
    val action: Int,
    val function: Int,
) {
    val sideLabel: String
        get() = when (deviceType) {
            1 -> "Левый"
            2 -> "Правый"
            4 -> "Левый + правый"
            else -> "Устройство $deviceType"
        }

    val gestureLabel: String
        get() = when (action) {
            1 -> "Одно касание"
            2 -> "Двойное касание"
            3 -> "Тройное касание"
            4 -> "Касание и удержание"
            5 -> "Смахивание вверх"
            6 -> "Смахивание вниз"
            else -> "Действие $action"
        }

    val functionLabel: String get() = TouchFunction.fromRaw(function)?.title ?: "Неизвестная функция"

    val editableFunctions: List<TouchFunction>
        get() = when (action) {
            2 -> listOf(
                TouchFunction.NONE,
                TouchFunction.PLAY_PAUSE,
                TouchFunction.PREVIOUS_TRACK,
                TouchFunction.NEXT_TRACK,
                TouchFunction.VOICE_ASSISTANT_ALT,
            )
            3 -> listOf(
                TouchFunction.NONE,
                TouchFunction.PREVIOUS_TRACK,
                TouchFunction.NEXT_TRACK,
                TouchFunction.VOICE_ASSISTANT_ALT,
                TouchFunction.GAME_MODE,
                TouchFunction.VOLUME_UP,
                TouchFunction.VOLUME_DOWN,
            )
            4 -> listOf(
                TouchFunction.NONE,
                TouchFunction.NOISE_CONTROL,
                TouchFunction.VOICE_ASSISTANT_ALT,
                TouchFunction.GAME_MODE,
            )
            else -> emptyList()
        }

    fun encodeWith(function: TouchFunction): ByteArray = byteArrayOf(
        deviceType.toByte(),
        button.toByte(),
        action.toByte(),
        function.rawValue.toByte(),
    )
}

enum class TouchFunction(val rawValue: Int, val title: String) {
    NONE(0, "Нет действия"),
    PLAY_PAUSE(1, "Воспроизведение / пауза"),
    VOICE_ASSISTANT(3, "Голосовой помощник"),
    VOICE_ASSISTANT_ALT(4, "Голосовой помощник"),
    PREVIOUS_TRACK(5, "Предыдущий трек"),
    NEXT_TRACK(6, "Следующий трек"),
    NOISE_CONTROL(8, "Переключение режимов шумоподавления"),
    VOLUME_UP(11, "Увеличить громкость"),
    VOLUME_DOWN(12, "Уменьшить громкость"),
    SWITCH_DEVICES(13, "Переключить устройство"),
    GAME_MODE(17, "Игровой режим"),
    FACE_TRANSLATION(26, "Перевод разговора"),
    SIMULTANEOUS_TRANSLATION(27, "Синхронный перевод"),
    AI_ASSISTANT(31, "ИИ-помощник");

    companion object {
        fun fromRaw(rawValue: Int): TouchFunction? = entries.firstOrNull { it.rawValue == rawValue }
    }
}
