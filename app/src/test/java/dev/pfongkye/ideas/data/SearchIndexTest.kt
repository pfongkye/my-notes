package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SearchIndexTest {
    private lateinit var db: IdeasDatabase
    private lateinit var cards: CardDao
    private lateinit var captures: CaptureDao
    private lateinit var search: SearchRepository
    private lateinit var repo: CardRepository
    private var nextId = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        cards = db.cardDao()
        captures = db.captureDao()
        search = SearchRepository(db, db.searchDao())
        repo = CardRepository(db, cards)
    }

    @After
    fun tearDown() = db.close()

    private fun newCapture(type: CaptureType = CaptureType.VOICE, at: Long = 1): String = runBlocking {
        val id = "cap${nextId++}"
        captures.insertCapture(CaptureEntity(id, type, at, at, CaptureStatus.PROCESSING, null))
        id
    }

    /** A card with its own capture. Returns the card id. */
    private fun addCard(
        title: String,
        summary: String = "",
        body: String = "",
        tags: List<String> = emptyList(),
        questions: List<String> = emptyList(),
        at: Long = 1,
        status: CardStatus = CardStatus.INBOX,
        type: CaptureType = CaptureType.VOICE,
        capture: String = newCapture(type, at),
    ): String = runBlocking {
        val id = "card${nextId++}"
        assertTrue(cards.insertDraftAsCard(CardEntity(id, title, summary, body, status, at, at, "", "v1"), capture, tags, questions))
        id
    }

    private fun extraction(capture: String, kind: ExtractionKind, text: String, media: String? = null) = runBlocking {
        cards.upsertExtraction(ExtractionEntity("e${nextId++}", capture, media, kind, text, "P", "m", null, nextId.toLong()))
    }

    private fun ids(query: String, filters: SearchFilters = SearchFilters()): List<String> =
        runBlocking { search.search(query, filters).map { it.cardId } }

    @Test
    fun drawingSourceIsToldFromPhotoBySidecarFile() {
        val dir = java.nio.file.Files.createTempDirectory("files").toFile()
        val repo = SearchRepository(db, db.searchDao(), dir)
        fun imageCard(title: String, name: String, drawing: Boolean): String {
            val capture = newCapture(CaptureType.IMAGE)
            runBlocking { captures.insertMedia(MediaEntity("m$name", capture, MediaKind.IMAGE, "media/$name.png", null, null, 1, 1)) }
            if (drawing) java.io.File(dir, "media/$name.ink").apply { parentFile!!.mkdirs() }.writeText("x")
            return addCard(title, capture = capture)
        }
        val drawing = imageCard("Schema velo", "a", true)
        val photo = imageCard("Photo velo", "b", false)
        val voice = addCard("Voix velo")
        fun ids(sources: Set<SearchSource>, query: String = "velo") =
            runBlocking { repo.search(query, SearchFilters(sources = sources)).map { it.cardId }.toSet() }
        assertEquals(setOf(drawing), ids(setOf(SearchSource.DRAWING)))
        assertEquals(setOf(photo), ids(setOf(SearchSource.PHOTO)))
        assertEquals(setOf(drawing, voice), ids(setOf(SearchSource.DRAWING, SearchSource.VOICE)))
        assertEquals(setOf(drawing), ids(setOf(SearchSource.DRAWING), query = ""))
        dir.deleteRecursively()
    }

    @Test
    fun findsACardByTheTextOfOneOfItsTasks_andForgetsItWhenTheTaskIsDeleted() = runBlocking {
        val plain = addCard("Courses")
        val other = addCard("Autre")
        val task = repo.addTask(plain, "Acheter des clémentines")!!
        assertEquals(listOf(plain), ids("clementines"))
        assertEquals(setOf(plain), search.search("clementines").map { it.cardId }.toSet())
        assertEquals(MatchField.NOTE, search.search("clementines").single().matchedIn.first())
        assertTrue(SearchIndexSql.matchesCards(db.openHelper.writableDatabase))

        repo.editTaskText(task.id, "Acheter du pain")
        assertTrue(ids("clementines").isEmpty())
        assertEquals(listOf(plain), ids("pain"))

        repo.deleteTask(task.id)
        assertTrue(ids("pain").isEmpty())
        assertTrue(SearchIndexSql.matchesCards(db.openHelper.writableDatabase))
        assertEquals(listOf(other), ids("autre"))
    }

    @Test
    fun findsAccentedAndLigatureText_withUnaccentedQueries() {
        val ecole = addCard("Réunion à l'école")
        val elena = addCard("Idée d'Eléna")
        val sync = addCard("Plan", body = "La synchronisation des notes")
        val ete = addCard("Vacances", summary = "Un été en Bretagne")
        val oeuvre = addCard("Une œuvre majeure")
        val ca = addCard("Ça marche")

        assertEquals(listOf(ecole), ids("ecole"))
        assertEquals(listOf(ecole), ids("école"))
        assertEquals(listOf(ecole), ids("ÉCOLE"))
        assertEquals(listOf(elena), ids("elena"))
        assertEquals(listOf(elena), ids("Eléna"))
        assertEquals(listOf(sync), ids("sync"))
        assertEquals(listOf(ete), ids("ete"))
        assertEquals(listOf(ete), ids("l'été"))
        assertEquals(listOf(oeuvre), ids("oeuvre"))
        assertEquals(listOf(oeuvre), ids("œuvre"))
        assertEquals(listOf(oeuvre), ids("OEUVRE"))
        assertEquals(listOf(ca), ids("ca"))
        assertEquals(listOf(ca), ids("ça"))
    }

    @Test
    fun termsAreAnded_andQuotedPhrasesNeedTheWordsTogether() {
        val both = addCard("Fiche sanitaire de l'enfant", body = "à remplir")
        val apart = addCard("Sanitaire", body = "une fiche")
        assertEquals(setOf(both, apart), ids("fiche sanitaire").toSet())
        assertEquals(listOf(both), ids("\"fiche sanitaire\""))
        assertEquals(emptyList<String>(), ids("fiche zzz"))
        assertEquals(listOf(both), ids("fich sanit enf"))
    }

    @Test
    fun markdownSyntaxIsNotSearchable_butItsWordsAre() {
        val id = addCard("Notes", body = "## Heading\n- **bold** item with [a link](http://example.com/secret)\n```\ncode block\n```")
        assertEquals(listOf(id), ids("bold"))
        assertEquals(listOf(id), ids("link"))
        assertEquals(listOf(id), ids("code"))
        assertEquals(emptyList<String>(), ids("secret"))
        assertEquals(emptyList<String>(), ids("http"))
    }

    @Test
    fun hostileQueriesNeverThrow() {
        addCard("Hello world")
        for (raw in listOf("\"", "*", "OR", "a OR", "NEAR/2", "(", ")", "-", "title:", "x:y", "\"\"\"", "'", "a*b", "\u0000", "AND", "NOT", "^a", "{", "\\", "\"unterminated phrase", "𝒳", "a".repeat(5000))) {
            ids(raw)
        }
        assertEquals(1, ids("hello OR").size)
        assertEquals(0, ids("hello OR zzz").size)
    }

    @Test
    fun ranking_titleAndTagsBeforeSummaryBeforeBodyBeforeSourceText_thenNewest() {
        val transcriptOnly = addCard("Autre", at = 50)
        val source = cards.let { runBlocking { it.captureIdsForCardForTest(transcriptOnly) } }
        extraction(source, ExtractionKind.TRANSCRIPT, "un mot solaire dit à voix haute")
        val body = addCard("B", body = "panneau solaire", at = 40)
        val summary = addCard("S", summary = "panneau solaire", at = 30)
        val tag = addCard("T", tags = listOf("solaire"), at = 20)
        val titleOld = addCard("Solaire", at = 10)
        val titleNew = addCard("Solaire aussi", at = 60)

        assertEquals(listOf(titleNew, titleOld, tag, summary, body, transcriptOnly), ids("solaire"))
    }

    @Test
    fun hitsSayWhereTheyMatched() {
        val id = addCard("Panneau", tags = listOf("energie"), body = "du solaire")
        val cap = runBlocking { cards.captureIdsForCardForTest(id) }
        extraction(cap, ExtractionKind.TRANSCRIPT, "le solaire coûte cher")
        extraction(cap, ExtractionKind.OCR, "facture solaire")
        extraction(cap, ExtractionKind.DIAGRAM, "graph TD; Solaire --> Batterie")
        val hit = runBlocking { search.search("solaire").single() }
        assertEquals(setOf(MatchField.NOTE, MatchField.TRANSCRIPT, MatchField.IMAGE_TEXT, MatchField.DIAGRAM), hit.matchedIn.toSet())
        assertEquals(MatchField.NOTE, hit.matchedIn.first())
        assertEquals(listOf(MatchField.TAG), runBlocking { search.search("energie").single().matchedIn })
        assertEquals(listOf(MatchField.TITLE), runBlocking { search.search("panneau").single().matchedIn })
        assertEquals(listOf(MatchField.DIAGRAM), runBlocking { search.search("batterie").single().matchedIn })
    }

    @Test
    fun snippet_highlightsTheOriginalWordWithItsAccents() = runBlocking {
        val id = addCard("Titre", body = "Aujourd'hui nous avons vu une œuvre magnifique à l'école des beaux-arts.")
        val hit = search.search("oeuvre ecole").single()
        val snippet = search.snippet(hit, "oeuvre ecole")!!
        assertEquals(MatchField.NOTE, snippet.field)
        assertEquals(listOf("œuvre", "école"), snippet.highlights.map { snippet.text.substring(it) })
        assertEquals(id, hit.cardId)
    }

    @Test
    fun snippet_isWindowedAroundTheFirstMatch() = runBlocking {
        val long = "mot ".repeat(100) + "Éléphant rose " + "fin ".repeat(100)
        addCard("Titre", body = long)
        val snippet = search.snippet(search.search("elephant").single(), "elephant")!!
        assertTrue(snippet.text.startsWith("\u2026") && snippet.text.endsWith("\u2026"))
        assertTrue(snippet.text.length < 200)
        assertEquals(listOf("Éléphant"), snippet.highlights.map { snippet.text.substring(it) })
    }

    @Test
    fun snippet_ofATitleMatch_andNullWithoutAQuery() = runBlocking {
        addCard("Café Müller")
        val hit = search.search("muller").single()
        val snippet = search.snippet(hit, "muller")!!
        assertEquals(MatchField.TITLE, snippet.field)
        assertEquals("Café Müller", snippet.text)
        assertEquals(listOf(5..10), snippet.highlights)
        assertEquals(null, search.snippet(hit, "  "))
    }

    // ---- maintenance: every writer keeps the index in step ----

    @Test
    fun create_indexesTitleTagsQuestionsAndBody() {
        val id = addCard("Idée", summary = "résumé", body = "corps", tags = listOf("jardin"), questions = listOf("Quel budget ?"))
        for (word in listOf("idee", "resume", "corps", "jardin", "budget")) assertEquals(word, listOf(id), ids(word))
    }

    @Test
    fun editText_updatesTheIndex() = runBlocking {
        val id = addCard("Ancien titre", body = "ancien corps")
        repo.editText(cards.getCard(id)!!, "Nouveau titre", "", "nouveau corps")
        assertEquals(emptyList<String>(), ids("ancien"))
        assertEquals(listOf(id), ids("nouveau"))
    }

    @Test
    fun tagAndQuestionEdits_updateTheIndex() = runBlocking {
        val id = addCard("X", tags = listOf("vieux"), questions = listOf("ancienne ?"))
        repo.editTags(id, listOf("neuf"))
        repo.editQuestions(id, listOf("nouvelle ?"))
        assertEquals(emptyList<String>(), ids("vieux"))
        assertEquals(emptyList<String>(), ids("ancienne"))
        assertEquals(listOf(id), ids("neuf"))
        assertEquals(listOf(id), ids("nouvelle"))
    }

    @Test
    fun refreshFromDraft_updatesTheIndex() = runBlocking {
        val cap = newCapture()
        val id = addCard("Premier", tags = listOf("a"), capture = cap)
        val draft = dev.pfongkye.ideas.ai.IdeaDraft("Second", "résumé frais", "corps frais", listOf("b"), listOf("encore ?"), "v2")
        assertTrue(cards.refreshFromDraft(cap, draft, 5))
        assertEquals(emptyList<String>(), ids("premier"))
        assertEquals(listOf(id), ids("second"))
        assertEquals(listOf(id), ids("frais"))
        assertEquals(listOf(id), ids("encore"))
    }

    @Test
    fun transcript_isIndexedWhenSavedBeforeAndAfterTheCard() = runBlocking {
        val cap = newCapture()
        extraction(cap, ExtractionKind.TRANSCRIPT, "transcription préalable")
        val id = addCard("C", capture = cap)
        assertEquals(listOf(id), ids("prealable"))
        extraction(cap, ExtractionKind.OCR, "texte lu sur la photo")
        assertEquals(listOf(id), ids("photo"))
    }

    @Test
    fun replaceImageReading_swapsTheIndexedText_andBlankDiagramsAreSkipped() = runBlocking {
        val cap = newCapture(CaptureType.IMAGE)
        captures.insertMedia(MediaEntity("m1", cap, MediaKind.IMAGE, "p.png", null, 1, 1, 1))
        val id = addCard("Photo", capture = cap)
        cards.replaceImageReading("m1", listOf(ExtractionEntity("o1", cap, "m1", ExtractionKind.OCR, "premier texte", "P", "m", null, 1)), emptyList())
        assertEquals(listOf(id), ids("premier"))
        cards.replaceImageReading(
            "m1",
            listOf(
                ExtractionEntity("o2", cap, "m1", ExtractionKind.OCR, "second texte", "P", "m", null, 2),
                ExtractionEntity("d1", cap, "m1", ExtractionKind.DIAGRAM, "  ", "P", "m", null, 2),
            ),
            emptyList(),
        )
        assertEquals(listOf(id), ids("texte"))
        assertEquals(listOf(id), ids("second"))
        cards.replaceImageReading("m1", emptyList(), listOf(ExtractionKind.OCR))
        assertEquals(emptyList<String>(), ids("second"))
    }

    @Test
    fun relire_keepsThePreviousReadingSearchableUntilTheNewOneIsSaved() = runBlocking {
        val cap = newCapture(CaptureType.IMAGE)
        captures.insertMedia(MediaEntity("m1", cap, MediaKind.IMAGE, "p.png", null, 1, 1, 1))
        val id = addCard("Photo", capture = cap)
        extraction(cap, ExtractionKind.OCR, "ancienne lecture", media = "m1")
        extraction(cap, ExtractionKind.DIAGRAM, "graph LR; ancien --> noeud", media = "m1")
        extraction(cap, ExtractionKind.TRANSCRIPT, "voix conservée")
        assertEquals(listOf(id), ids("ancienne"))

        assertTrue(captures.markVisualMediaForReread(cap, 9))
        // A failed or stopped re-read leaves the old text on the detail screen, so it stays findable.
        assertEquals(listOf(id), ids("ancienne"))
        assertEquals(listOf(id), ids("noeud"))
        assertEquals(listOf(id), ids("conservee"))
        assertEquals(listOf(MatchField.IMAGE_TEXT), search.search("ancienne").single().matchedIn)

        // Saving the new reading deletes the previous ones and the index follows.
        cards.deleteExtractionsOfKinds("m1", listOf(ExtractionKind.OCR_PREVIOUS, ExtractionKind.DIAGRAM_PREVIOUS))
        extraction(cap, ExtractionKind.OCR, "lecture nouvelle", media = "m1")
        assertEquals(listOf(id), ids("nouvelle"))
        assertEquals(emptyList<String>(), ids("ancienne"))
        assertEquals(emptyList<String>(), ids("noeud"))
    }

    @Test
    fun staleText_isFoundByTheDeepCheckAndRepaired() = runBlocking {
        val id = addCard("Vélo", body = "guidon")
        val raw = db.openHelper.writableDatabase
        assertTrue(SearchIndexSql.matchesCards(raw))
        // Same ids, old text: what a restored or hand-edited database can hold.
        raw.execSQL("UPDATE card SET bodyMd = 'selle' WHERE id = '$id'")
        assertTrue(SearchIndexSql.isConsistent(raw))
        assertFalse(SearchIndexSql.matchesCards(raw))
        assertTrue(search.ensureConsistentIndex())
        assertEquals(listOf(id), ids("selle"))
        assertEquals(emptyList<String>(), ids("guidon"))
        assertFalse(search.ensureConsistentIndex())
    }

    @Test
    fun snippets_forManyHitsMatchTheSingleSnippets() = runBlocking {
        val a = addCard("Café", tags = listOf("boisson"), body = "un grand **café** noir")
        val b = addCard("Autre", summary = "du café aussi")
        val c = addCard("Rien")
        val hits = search.search("cafe")
        val batch = search.snippets(hits, "cafe")
        assertEquals(hits.map { search.snippet(it, "cafe") }, batch)
        assertEquals(setOf(a, b), hits.map { it.cardId }.toSet())
        assertTrue(batch.all { it != null })
        assertTrue(c !in hits.map { it.cardId })
        assertEquals(listOf(null), search.snippets(listOf(SearchHit("gone", 1, 1, listOf(MatchField.TITLE))), "cafe"))
    }

    @Test
    fun numberLikeCharacters_areRankedAndShownLikeTheIndexSplitsThem() = runBlocking {
        val id = addCard("Formule", body = "x² et ½ tasse, chapitre Ⅳ")
        for (q in listOf("x²", "½", "Ⅳ")) {
            val hit = search.search(q).single()
            assertEquals(id, hit.cardId)
            assertTrue(q, hit.score > 0 && hit.matchedIn.isNotEmpty())
            assertTrue(q, search.snippet(hit, q) != null)
        }
    }

    @Test
    fun sourceFilter_readsOnlyTheTypesAsked_andCaptureLessCardsAreText() = runBlocking {
        val voice = addCard("Idée voix", type = CaptureType.VOICE)
        val text = addCard("Idée texte", type = CaptureType.TEXT)
        val pdf = addCard("Idée pdf", type = CaptureType.PDF)
        // A card whose captures are gone has no source row.
        val orphan = addCard("Idée seule")
        db.openHelper.writableDatabase.execSQL("DELETE FROM card_capture WHERE cardId = '$orphan'")
        assertEquals(setOf(text, orphan), ids("idee", SearchFilters(sources = setOf(SearchSource.TEXT))).toSet())
        assertEquals(setOf(voice, pdf), ids("idee", SearchFilters(sources = setOf(SearchSource.VOICE, SearchSource.PDF))).toSet())
        assertEquals(emptyList<String>(), ids("idee", SearchFilters(sources = setOf(SearchSource.PHOTO), includeHidden = true)))
    }

    @Test
    fun observeChanges_emitsWhenACardChanges() = runBlocking {
        val flow = db.searchDao().observeChanges()
        val first = flow.first()
        addCard("Nouveau")
        assertTrue(flow.first() != first)
    }

    @Test
    fun drawingReplaced_dropsItsOldReading() = runBlocking {
        val cap = newCapture(CaptureType.IMAGE)
        captures.insertMedia(MediaEntity("m1", cap, MediaKind.IMAGE, "p.png", null, 1, 1, 1))
        addCard("Dessin", capture = cap)
        extraction(cap, ExtractionKind.OCR, "gribouillis", media = "m1")
        assertEquals(1, ids("gribouillis").size)
        captures.markMediaReplaced(cap, "m1", 10, 11)
        assertEquals(emptyList<String>(), ids("gribouillis"))
    }

    @Test
    fun deletingACard_removesItsRow() = runBlocking {
        val id = addCard("À supprimer")
        addCard("Autre")
        assertEquals(listOf(id), ids("supprimer"))
        repo.delete(id)
        assertEquals(emptyList<String>(), ids("supprimer"))
        assertEquals(1, ids("autre").size)
        assertTrue(SearchIndexSql.isConsistent(db.openHelper.writableDatabase))
    }

    @Test
    fun deletingACapture_removesItsReadingsFromTheCardsIndex() = runBlocking {
        val cap = newCapture()
        val id = addCard("Garde", capture = cap)
        extraction(cap, ExtractionKind.TRANSCRIPT, "parole perdue")
        assertEquals(listOf(id), ids("perdue"))
        captures.deleteCapture(cap)
        assertEquals(emptyList<String>(), ids("perdue"))
        assertEquals(listOf(id), ids("garde"))
    }

    @Test
    fun statusChange_keepsTheCardFoundAndFilterable() = runBlocking {
        val id = addCard("Statut")
        repo.setStatus(id, CardStatus.ARCHIVED)
        assertEquals(emptyList<String>(), ids("statut"))
        assertEquals(listOf(id), ids("statut", SearchFilters(includeHidden = true)))
        assertEquals(listOf(id), ids("statut", SearchFilters(statuses = setOf(CardStatus.ARCHIVED))))
        assertEquals(emptyList<String>(), ids("statut", SearchFilters(statuses = setOf(CardStatus.INBOX, CardStatus.KEPT))))
    }

    // ---- rebuild and consistency ----

    @Test
    fun rebuild_restoresAnEmptiedIndex_andTheCheckNoticesTheDifference() = runBlocking {
        val a = addCard("Alpha", tags = listOf("t1"))
        val b = addCard("Beta")
        val raw = db.openHelper.writableDatabase
        assertTrue(SearchIndexSql.isConsistent(raw))

        raw.execSQL("DELETE FROM search_index WHERE cardId = '$a'")
        assertFalse(SearchIndexSql.isConsistent(raw))
        assertTrue(search.ensureConsistentIndex())
        assertEquals(listOf(a), ids("alpha"))
        assertEquals(listOf(a), ids("t1"))
        assertFalse(search.ensureConsistentIndex())

        raw.execSQL("INSERT INTO search_index (cardId, title, tags, summary, body, questions, transcript, imageText, diagram) VALUES ('ghost', 'fantome', '', '', '', '', '', '', '')")
        assertFalse(SearchIndexSql.isConsistent(raw))
        assertEquals(2, search.rebuildIndex())
        assertEquals(emptyList<String>(), ids("fantome"))
        assertEquals(listOf(b), ids("beta"))
        assertTrue(SearchIndexSql.isConsistent(raw))
    }

    // ---- filters ----

    @Test
    fun filters_statusTagsSourceAndDates() = runBlocking {
        val inboxVoice = addCard("Vélo", at = 100, tags = listOf("sport", "ville"))
        val keptPdf = addCard("Vélo électrique", at = 200, status = CardStatus.KEPT, type = CaptureType.PDF, tags = listOf("sport"))
        val archivedImage = addCard("Vélo rouge", at = 300, status = CardStatus.ARCHIVED, type = CaptureType.IMAGE)
        val sport = db.cardDao().observeCard(inboxVoice).first()!!.tags.first { it.name == "sport" }.id
        val ville = db.cardDao().observeCard(inboxVoice).first()!!.tags.first { it.name == "ville" }.id

        assertEquals(setOf(inboxVoice, keptPdf), ids("velo").toSet())
        assertEquals(setOf(inboxVoice, keptPdf, archivedImage), ids("velo", SearchFilters(includeHidden = true)).toSet())
        assertEquals(listOf(keptPdf), ids("velo", SearchFilters(statuses = setOf(CardStatus.KEPT))))
        assertEquals(setOf(inboxVoice, keptPdf), ids("velo", SearchFilters(tagIds = setOf(sport))).toSet())
        assertEquals(listOf(inboxVoice), ids("velo", SearchFilters(tagIds = setOf(sport, ville))))
        assertEquals(listOf(archivedImage), ids("velo", SearchFilters(sources = setOf(SearchSource.PHOTO), includeHidden = true)))
        assertEquals(setOf(inboxVoice, keptPdf), ids("velo", SearchFilters(sources = setOf(SearchSource.VOICE, SearchSource.PDF))).toSet())
        assertEquals(listOf(keptPdf), ids("velo", SearchFilters(from = 150, to = 250)))
        assertEquals(listOf(archivedImage, keptPdf), ids("velo", SearchFilters(from = 150, includeHidden = true)))
        assertEquals(
            listOf(keptPdf),
            ids("velo", SearchFilters(statuses = setOf(CardStatus.KEPT, CardStatus.INBOX), tagIds = setOf(sport), sources = setOf(SearchSource.PDF), from = 100, to = 200)),
        )
        assertEquals(emptyList<String>(), ids("velo", SearchFilters(statuses = setOf(CardStatus.KEPT), sources = setOf(SearchSource.VOICE))))
    }

    @Test
    fun emptyQueryWithFilters_listsMatchingCardsNewestFirst() = runBlocking {
        val old = addCard("A", at = 1)
        val new = addCard("B", at = 2, status = CardStatus.KEPT)
        assertEquals(listOf(new, old), ids(""))
        assertEquals(listOf(new, old), ids("***"))
        assertEquals(listOf(new), ids("", SearchFilters(statuses = setOf(CardStatus.KEPT))))
        assertTrue(search.search("").all { it.matchedIn.isEmpty() })
    }

    @Test
    fun tagCounts_listTagsInUseWithTheirCards() = runBlocking {
        addCard("1", tags = listOf("a", "b"))
        addCard("2", tags = listOf("a"))
        val unused = addCard("3", tags = listOf("c"))
        repo.editTags(unused, emptyList())
        assertEquals(listOf("a" to 2, "b" to 1), search.observeTagCounts().first().map { it.name to it.cards })
    }

    // ---- performance ----

    @Test
    fun fiveThousandCards_searchIsFast() = runBlocking {
        val raw = db.openHelper.writableDatabase
        val words = listOf("synchronisation", "jardin", "école", "vélo", "projet", "budget", "œuvre", "solaire", "recette", "voyage")
        raw.beginTransaction()
        try {
            raw.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('perf', 'VOICE', 1, 1, 'DONE', NULL)")
            for (i in 0 until 5000) {
                val body = (0 until 60).joinToString(" ") { words[(i * 7 + it * 3) % words.size] + it }
                raw.execSQL(
                    "INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES (?, ?, ?, ?, 'INBOX', ?, ?, '', 'v')",
                    arrayOf<Any>("p$i", "Idée ${words[i % words.size]} $i", "Résumé ${words[(i + 1) % words.size]}", body, i.toLong(), i.toLong()),
                )
                raw.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES (?, 'perf')", arrayOf<Any>("p$i"))
            }
            raw.setTransactionSuccessful()
        } finally {
            raw.endTransaction()
        }
        val rebuildStart = System.nanoTime()
        assertEquals(5000, search.rebuildIndex())
        val rebuildMs = (System.nanoTime() - rebuildStart) / 1_000_000
        assertTrue(SearchIndexSql.isConsistent(raw))

        search.search("synchro") // warm up
        val timings = (1..5).map {
            val start = System.nanoTime()
            val hits = search.search("synchro jardin")
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue(hits.isNotEmpty())
            ms
        }
        val filtered = System.nanoTime().let {
            search.search("projet", SearchFilters(statuses = setOf(CardStatus.INBOX), sources = setOf(SearchSource.VOICE), from = 100, to = 4000))
            (System.nanoTime() - it) / 1_000_000
        }
        val single = System.nanoTime().let {
            val n = search.search("oeuvre").size
            (System.nanoTime() - it) / 1_000_000 to n
        }
        println("SEARCH_PERF rebuild5000=${rebuildMs}ms search(2 terms) runs=$timings filtered=${filtered}ms single=${single.first}ms hits=${single.second}")
        assertTrue("search took ${timings.min()} ms", timings.min() < 2000)
    }
}

private suspend fun CardDao.captureIdsForCardForTest(cardId: String): String = captureIdsForCard(cardId).first()
