package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnStep
import java.io.File
import java.io.IOException

/** Reads the real prompt files, so a renamed or broken prompt fails a test. */
class AssetFilePromptLoader : PromptLoader {
    override fun load(name: String) = Prompt(name, File("src/main/assets/prompts/$name.txt").readText().trim())
}

class ScriptedAnswerer(private val replies: MutableList<String>) : Answerer {
    val calls = mutableListOf<Pair<String, String>>()

    override suspend fun answer(system: String, user: String): String {
        calls += system to user
        return if (replies.isEmpty()) "{}" else replies.removeAt(0)
    }
}

class FakeReader(private val text: String = "page text") : ImageReader {
    var reads = 0

    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        reads++
        return ImageContent(text, null, "ON_DEVICE", "fake")
    }
}

class FakeModels(var answerer: ScriptedAnswerer = ScriptedAnswerer(mutableListOf()), val reader: FakeReader = FakeReader()) : IngestModels {
    override fun text(decision: LearnAiDecision) = answerer

    override fun reader(decision: LearnAiDecision) = reader
}

class FakeGate(var decision: LearnAiDecision = LearnAiDecision.UseDevice) : IngestAiGate {
    val asked = mutableListOf<LearnStep>()
    val acknowledged = mutableListOf<Provider>()

    override suspend fun decide(profileId: String, step: LearnStep): LearnAiDecision {
        asked += step
        return decision
    }

    override suspend fun acknowledgeFirstUse(profileId: String, provider: Provider) {
        acknowledged += provider
    }
}

class FakeHttp(private val routes: MutableMap<String, FetchResponse> = mutableMapOf()) : HttpFetcher {
    val requested = mutableListOf<String>()

    fun route(url: String, response: FetchResponse) {
        routes[url] = response
    }

    fun html(url: String, body: String, type: String = "text/html; charset=utf-8") = route(url, response(200, type, body))

    override suspend fun get(url: String, maxBytes: Long): FetchResponse {
        requested += url
        return routes[url] ?: if (url.endsWith("/robots.txt")) response(404, null, "") else throw IOException("no route $url")
    }

    companion object {
        fun response(code: Int, type: String?, body: String, location: String? = null, truncated: Boolean = false) =
            FetchResponse(code, type, location, body.toByteArray(), truncated)
    }
}

fun profile(kind: LearnerKind = LearnerKind.ADULT, id: String = "p1") =
    LearnerProfile(id, "Ana", LearnAvatar.BLUE, kind, "Year 5", ContentLanguage.EN, 0L)

const val ARTICLE = """# Photosynthesis

Plants make sugar from light. The green pigment chlorophyll absorbs sunlight in the leaves.

## Inputs

Photosynthesis needs carbon dioxide and water as its inputs. Plants take carbon dioxide from the air.

## Outputs

Photosynthesis releases oxygen as a by-product. Glucose is stored as starch in the plant."""

fun cardsJson(vararg cards: String) = """{"cards":[${cards.joinToString(",")}]}"""

fun card(
    prompt: String,
    answer: String = "chlorophyll",
    passage: String = "P1",
    quote: String = "The green pigment chlorophyll absorbs sunlight",
    type: String = "short_answer",
    level: String = "recall",
    distractors: String = "[]",
) = """{"type":"$type","level":"$level","prompt":"$prompt","answer":"$answer","distractors":$distractors,"explanation":"","passage":"$passage","quote":"$quote"}"""

val allowAll: suspend (String) -> CloudAllowed = { CloudAllowed.Yes }
