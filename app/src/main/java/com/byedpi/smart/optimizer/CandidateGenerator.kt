package com.byedpi.smart.optimizer

/**
 * Builds the ordered list of optimization candidates:
 *  - candidate #0 is always DIRECT (no bypass),
 *  - followed by the catalog strategies ordered by historical success
 *    (PriorsStore), stable on ties.
 */
class CandidateGenerator(private val priors: PriorsStore) {

    fun generate(strategies: List<String>): List<Candidate> {
        val direct = Candidate(
            id = ID_DIRECT,
            kind = CandidateKind.DIRECT,
            args = "",
            displayName = ID_DIRECT,
        )

        val ordered = strategies
            .mapIndexed { index, args -> index to args }
            .sortedWith(
                compareByDescending<Pair<Int, String>> { (index, _) ->
                    priors.priorValue(idFor(index, strategies))
                }.thenBy { (index, _) -> index }
            )
            .mapIndexed { position, (index, args) ->
                Candidate(
                    id = idFor(index, strategies),
                    kind = CandidateKind.STRATEGY,
                    args = args,
                    displayName = shortLabel(args, position + 1),
                )
            }

        return listOf(direct) + ordered
    }

    companion object {
        const val ID_DIRECT = "direct"

        /** Stable id independent of prior-ordering. */
        fun idFor(catalogIndex: Int, strategies: List<String>): String =
            "s$catalogIndex:${strategies[catalogIndex].hashCode()}"

        fun shortLabel(args: String, position: Int): String {
            val compact = args.replace(Regex("\\s+"), " ").trim()
            return if (compact.length <= 40) "#$position $compact" else "#$position ${compact.take(40)}…"
        }
    }
}
