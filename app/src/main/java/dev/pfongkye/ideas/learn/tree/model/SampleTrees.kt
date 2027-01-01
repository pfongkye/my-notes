package dev.pfongkye.ideas.learn.tree.model

import kotlin.random.Random

/** Sample data for the demo screen, tests and screenshots. Not used by the database. */
object SampleTrees {
    private fun n(id: String, parent: String?, title: String, mastery: Float, due: Int = 0, decay: Float = 0f, locked: Boolean = false, level: Int = 0) =
        SkillNode(id, parent, title, mastery, due, decay, locked, level)

    /** A small hand-made tree with 4 domains, a 4 level branch (Software > Engineering > AI > ...), locked and overdue nodes. */
    fun small(): SkillTree = SkillTree(
        listOf(
            n("maths", null, "Maths", 0.55f, 12, 0.3f, level = 3),
            n("algebra", "maths", "Algebra", 0.7f, 6, 0.5f, level = 3),
            n("linear", "algebra", "Linear equations", 0.9f, level = 4),
            n("factor", "algebra", "Factorising", 0.5f, 6, 0.6f, level = 2),
            n("quadratic", "algebra", "Quadratics", 0f, locked = true),
            n("geometry", "maths", "Geometry", 0.4f, 3, level = 2),
            n("theorems", "geometry", "Theorems", 0.35f, 3, level = 1),
            n("pythagoras", "theorems", "Pythagoras", 0.6f, level = 2),
            n("thales", "theorems", "Thales", 0.1f, level = 1),
            n("area", "geometry", "Areas", 0.6f, level = 2),
            n("stats", "maths", "Statistics", 0.15f, 3, 0.2f, level = 1),
            n("history", null, "History", 0.3f, 2, level = 2),
            n("antiquity", "history", "Antiquity", 0.5f, level = 2),
            n("rome", "history", "Rome", 0.2f, 2, 0.4f, level = 1),
            n("medieval", "history", "Middle Ages", 0f, locked = true),
            n("software", null, "Software", 0.45f, 8, 0.2f, level = 3),
            n("engineering", "software", "Engineering", 0.5f, 5, 0.3f, level = 3),
            n("ai", "engineering", "AI", 0.4f, 4, 0.4f, level = 2),
            n("ml", "ai", "Machine learning", 0.45f, 3, 0.5f, level = 2),
            n("llm", "ai", "Language models", 0.2f, 1, level = 1),
            n("agents", "ai", "Agents", 0f, locked = true),
            n("testing", "engineering", "Testing", 0.8f, level = 4),
            n("git", "engineering", "Version control", 0.95f, level = 5),
            n("langs", "software", "Languages", 0.35f, 3, level = 2),
            n("kotlin", "langs", "Kotlin", 0.7f, 1, level = 3),
            n("rust", "langs", "Rust", 0.1f, 2, 0.3f, level = 1),
            n("french", null, "French", 0.6f, 1, level = 3),
            n("grammar", "french", "Grammar", 0.6f, 1, level = 3),
            n("vocab", "french", "Vocabulary", 0.65f, level = 3),
        ),
    )

    private val domainNames = listOf("Maths", "History", "Software", "Biology", "Languages", "Music", "Physics", "Geography")
    private val topics = listOf("Basics", "Theory", "Practice", "Methods", "Models", "Tools", "Examples", "History", "Advanced", "Applications")

    /** Deterministic tree of exactly [count] nodes (at least the domains), with mixed mastery, due, decay and locked values. */
    fun generate(count: Int = 200, domains: Int = 5, seed: Int = 7): SkillTree {
        require(domains in 1..domainNames.size && count >= domains)
        val rnd = Random(seed)
        val out = ArrayList<SkillNode>(count)
        val queue = ArrayDeque<Pair<String, Int>>()
        fun make(id: String, parent: String?, title: String, depth: Int): SkillNode {
            val locked = depth >= 2 && rnd.nextFloat() < 0.12f
            val due = if (!locked && rnd.nextFloat() < 0.35f) rnd.nextInt(1, 9) else 0
            return SkillNode(
                id, parent, title,
                mastery = if (locked) 0f else rnd.nextFloat(),
                dueCount = due,
                decay = if (due > 0) rnd.nextFloat() else 0f,
                locked = locked,
                level = if (locked) 0 else rnd.nextInt(0, 6),
            )
        }
        for (i in 0 until domains) {
            out += make("d$i", null, domainNames[i], 0)
            queue.addLast("d$i" to 0)
        }
        var next = 0
        while (out.size < count && queue.isNotEmpty()) {
            val (pid, depth) = queue.removeFirst()
            val kids = if (depth >= 3) 0 else rnd.nextInt(3, 6)
            for (k in 0 until kids) {
                if (out.size >= count) break
                val id = "n${next++}"
                out += make(id, pid, "${topics[(next + k) % topics.size]} ${next}", depth + 1)
                queue.addLast(id to depth + 1)
            }
            // Keep growing if the queue would run dry before [count] is reached.
            if (queue.isEmpty() && out.size < count) queue.addLast(out[rnd.nextInt(domains)].id to 0)
        }
        return SkillTree(out)
    }
}
