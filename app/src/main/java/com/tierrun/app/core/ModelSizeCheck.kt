package com.tierrun.app.core

/**
 * Checks a GGUF file name against its size. A real model needs about 0.25 to 2 bytes per
 * parameter (depending on the quant). A name that says 26B with a 400 MB file is not a full
 * model: it is likely a draft (MTP), test, or broken file.
 */
object ModelSizeCheck {
    /** Lowest believable bytes per parameter (about 1 bit per weight). */
    private const val MIN_BYTES_PER_PARAM = 0.12

    /** Smallest number of bytes a real GGUF with this many billion parameters should have. */
    fun minimumSizeBytes(paramsBillions: Double): Long {
        if (paramsBillions <= 0.0) return 0L
        return (paramsBillions * 1_000_000_000.0 * MIN_BYTES_PER_PARAM).toLong()
    }

    /** Reads the parameter count in billions from a model name, for example "26B" or "0.5B". */
    fun claimedParamsBillions(name: String): Double? {
        val regex = Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*b(?![a-z0-9])")
        val values = regex.findAll(name).mapNotNull { it.groupValues[1].toDoubleOrNull() }
        return values.maxOrNull()?.takeIf { it > 0.0 }
    }

    /** Returns a plain warning when the file is far too small for the size in its name. */
    fun warning(name: String, sizeBytes: Long): String? {
        if (sizeBytes <= 0L) return null
        val params = claimedParamsBillions(name) ?: return null
        if (sizeBytes >= minimumSizeBytes(params)) return null
        val label = if (params % 1.0 == 0.0) params.toInt().toString() else params.toString()
        return "Name says ${label}B, but the file is only ${Formatters.bytes(sizeBytes)}. " +
            "A real ${label}B model needs ${Formatters.bytes(minimumSizeBytes(params))} or more. " +
            "This is probably a draft (MTP), test, or broken file. It will not run as a full model."
    }
}
