package org.koitharu.kotatsu.mtl.ai

import kotlinx.serialization.json.Json

/** One shared reader for model dictionaries and provider replies; unknown keys are skipped. */
internal val TOLERANT_JSON = Json { ignoreUnknownKeys = true }
