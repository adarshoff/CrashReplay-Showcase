package com.crashreplay.ai.llm

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimType
import org.json.JSONObject

/**
 * Parses and validates the model's reply.
 *
 * Small models wrap JSON in prose, in markdown fences, or invent enum values that look
 * plausible. All three are treated as *parse failures with a reason*, and the reason is
 * fed back on the retry, because "you emitted an unknown type" produces a far better
 * second attempt than asking again identically.
 *
 * The one thing never done here is coercion. A type outside the enum is rejected
 * rather than mapped to the nearest match: silently turning an invented
 * `HIT_FROM_BEHIND` into `HIT_FROM_REAR` would put a claim the rider never made in
 * front of a verifier that would then confirm or deny it.
 */
sealed interface ClaimJson {
    data class Parsed(val claims: List<Claim>) : ClaimJson
    data class Invalid(val reason: String) : ClaimJson

    companion object {

        fun parse(raw: String): ClaimJson {
            val json = extractObject(raw)
                ?: return Invalid("no JSON object was found in the reply")

            val obj = runCatching { JSONObject(json) }.getOrElse {
                return Invalid("the JSON was malformed")
            }

            if (!obj.has("claims")) return Invalid("the object had no \"claims\" array")
            val array = obj.optJSONArray("claims")
                ?: return Invalid("\"claims\" was not an array")

            val claims = mutableListOf<Claim>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i)
                    ?: return Invalid("claim $i was not an object")

                val typeName = item.optString("type").takeIf { it.isNotBlank() }
                    ?: return Invalid("claim $i had no \"type\"")

                val type = ClaimType.entries.firstOrNull { it.name == typeName }
                    ?: return Invalid(
                        "\"$typeName\" is not one of the allowed types",
                    )

                claims += Claim(
                    type = type,
                    speedKmh = item.optDouble("speedKmh")
                        .takeIf { !it.isNaN() && it > 0 }
                        ?.toFloat(),
                    quote = item.optString("quote").takeIf { it.isNotBlank() },
                )
            }

            // An empty array is valid JSON but useless, and is usually the model
            // declining rather than the statement genuinely containing no claims.
            if (claims.isEmpty()) return Invalid("the \"claims\" array was empty")

            return Parsed(claims)
        }

        /**
         * Pulls the JSON object out of a reply that may be wrapped in prose or fences.
         *
         * Matching the outermost braces rather than stripping known fence markers:
         * small models wrap output in a surprising variety of ways, and the braces are
         * the one thing that is always there when there is any JSON at all.
         */
        private fun extractObject(raw: String): String? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return raw.substring(start, end + 1)
        }
    }
}
