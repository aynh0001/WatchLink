package com.wearlink.assistant.data

/** 三星型号 → 友好名称。 */
object WatchNames {

    private val map = mapOf(
        "SM-R960" to "Galaxy Watch6 Classic",
        "SM-R965" to "Galaxy Watch6 Classic",
        "SM-R930" to "Galaxy Watch6",
        "SM-R935" to "Galaxy Watch6",
        "SM-R940" to "Galaxy Watch6",
        "SM-R945" to "Galaxy Watch6",
        "SM-R950" to "Galaxy Watch6",
        "SM-R955" to "Galaxy Watch6",
        "SM-R920" to "Galaxy Watch5 Pro",
        "SM-R925" to "Galaxy Watch5 Pro",
        "SM-R900" to "Galaxy Watch5",
        "SM-R905" to "Galaxy Watch5",
        "SM-R910" to "Galaxy Watch5",
        "SM-R915" to "Galaxy Watch5",
        "SM-R870" to "Galaxy Watch4",
        "SM-R875" to "Galaxy Watch4",
        "SM-R880" to "Galaxy Watch4 Classic",
        "SM-R885" to "Galaxy Watch4 Classic",
        "SM-R890" to "Galaxy Watch4",
        "SM-R895" to "Galaxy Watch4",
        "SM-R861" to "Galaxy Watch FE",
        "SM-R866" to "Galaxy Watch FE"
    )

    fun friendly(rawModel: String): String {
        val model = rawModel.trim()
        if (model.isBlank()) return "Galaxy Watch"
        map[model]?.let { return "$it · $model" }
        val upper = model.uppercase()
        map[upper]?.let { return "$it · $upper" }
        return model
    }
}
