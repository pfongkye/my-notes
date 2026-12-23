package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.FormFiller
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import java.io.File

/** A microphone that writes a few bytes, so the runner has a file to transcribe and delete. */
class VfRecorder(var durationMs: Long? = 2_000) : DictationRecorder {
    var started = 0
    override fun start(file: File) {
        started++
        file.writeText("audio")
    }

    override fun stop(): Long? = durationMs
    override fun level() = 0.5f
}

/** Returns the texts one after the other. With [hang] the call never ends, like a slow model. */
class VfSpeech(private val texts: MutableList<String>, private val hang: Boolean = false) : SpeechToText {
    var calls = 0
    override suspend fun transcribe(audio: File, lang: String?): Transcript {
        calls++
        if (hang) kotlinx.coroutines.awaitCancellation()
        return Transcript(texts.removeFirst(), "ON_DEVICE", "fake")
    }
}

/** Answers with [answer] and records each call. [onCall] runs first, to observe the flow or to hang. */
class VfFiller(
    var answer: (List<FillTarget>) -> List<RawFill> = { emptyList() },
    var onCall: suspend (Int) -> Unit = {},
    var error: Exception? = null,
) : FormFiller {
    val transcripts = mutableListOf<String>()
    val chunks = mutableListOf<List<FillTarget>>()
    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
        transcripts += transcript
        chunks += targets
        onCall(chunks.size)
        error?.let { throw it }
        return answer(targets)
    }
}

class VfDisclosure(seen: Boolean = false, initial: Set<Provider> = emptySet()) : DisclosureStore {
    val providers = initial.toMutableSet()
    var marked = 0
    var seen: Boolean
        get() = providers.isNotEmpty()
        set(value) {
            if (value) providers += Provider.entries else providers.clear()
        }

    init {
        if (seen) this.seen = true
    }

    override fun seen(provider: Provider) = provider in providers
    override fun markSeen(provider: Provider) {
        providers += provider
        marked++
    }
}

fun textTarget(id: String, label: String, page: Int = 0) = FillTarget(id, page, TargetKind.TEXT, label)

fun groupTarget(id: String, label: String, options: List<String>, page: Int = 0) =
    FillTarget(id, page, TargetKind.CHECK_GROUP, label, options = options.map { TargetOption(it) })
