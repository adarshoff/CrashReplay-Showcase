package com.crashreplay.ai.llm

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StatementPartsTest {

    @Test
    fun `the device test statement splits into its three claims`() {
        assertThat(
            StatementParts.split(
                "I was going about 30, I break before it hit me, and it came from the left.",
            ),
        ).containsExactly(
            "I was going about 30",
            "I break before it hit me",
            "it came from the left",
        ).inOrder()
    }

    @Test
    fun `joining words split clauses`() {
        assertThat(
            StatementParts.split("I had stopped at the signal when a bus hit me from behind"),
        ).containsExactly("I had stopped at the signal", "a bus hit me from behind").inOrder()
    }

    @Test
    fun `every part is the rider's exact words`() {
        val statement = "Honestly, I was going slowly and I braked hard; then the car hit my bike!"

        StatementParts.split(statement).forEach {
            assertThat(statement).contains(it)
        }
    }

    @Test
    fun `a short fragment stays with its clause instead of standing alone`() {
        assertThat(StatementParts.split("I was going, about 30, when it hit me"))
            .containsExactly("I was going, about 30", "it hit me").inOrder()
    }

    @Test
    fun `a short opening word is joined forward`() {
        assertThat(StatementParts.split("Look, I was completely stopped"))
            .containsExactly("Look, I was completely stopped")
    }

    @Test
    fun `a single clause is one part`() {
        assertThat(StatementParts.split("I was not moving at all"))
            .containsExactly("I was not moving at all")
    }

    @Test
    fun `a blank statement has no parts`() {
        assertThat(StatementParts.split("   ")).isEmpty()
    }

    @Test
    fun `a ramble is capped, with the rest kept in the last part`() {
        val statement = (1..12).joinToString(". ") { "clause number $it here" }

        val parts = StatementParts.split(statement)

        assertThat(parts).hasSize(StatementParts.MAX_PARTS)
        assertThat(parts.last()).endsWith("clause number 12 here")
    }
}
