# Learn module (specification)

Status: specification only. Nothing is built and nothing is tested on a device.

Learn is an optional native module for learning with flashcards, spaced repetition, interleaving and gamification. Fields of knowledge appear as a navigable skill tree. The user can import documents and web pages to build cards and quizzes. The module is for personal use, even though the project is open source.

## 1. Fit with the existing app
- "Learn" is an optional module: a switch in Settings > Modules and a tab in the bottom bar, like PDF forms and Expenses (see `app/src/main/java/dev/pfongkye/ideas/modules/AppModules.kt`). With the switch off, the app is unchanged.
- Learn has its own Room database, `LearnDatabase`, separate from `IdeasDatabase`. A "Delete all Learn data" button works like the PDF module's. The database is included in backup and restore. Every table has a `profile_id`.
- The share target gets a third choice, "Learn", next to Notes and Forms.
- The module is bilingual. UI strings exist in English and French, like the rest of the app.
- Repo conventions:
  - Requirements go in `docs/requirements.md` and steps in `docs/tasks.md`. The last ones used are M9 and R20, so Learn takes M10 and R21 onward.
  - Tests are JVM unit tests. Roborazzi screenshots go in `docs/pr-screenshots/learn/`.
  - Everything is marked "device test pending" until it has run on a phone.
- Licensing:
  - The book "Learning How to Learn", the Coursera course, and their text and diagrams are treated as all rights reserved.
  - The page https://barbaraoakley.com/books/learning-how-to-learn/ was read on its date of review. Its footer says "© Barbara Oakley." It gives no license, no Creative Commons mention and no reuse terms. It offers free PDF downloads: a book excerpt, "My Learning Journal", "Test preparation checklist" and "10 Top Ideas to Help Your Learning and 10 Pitfalls", with Japanese and traditional Chinese versions.
  - Three of the four English PDFs were opened: "10 Top Ideas ... 10 Pitfalls", "My Learning Journal" and "Test preparation checklist". None contains a license or reuse terms. The journal carries only a credit line: "From Learning How to Learn: How to Succeed in School Without Spending All Your Time Studying; A Guide for Kids and Teens, by Barbara Oakley & Terrence Sejnowski, with Alistair McConville, (TarcherPerigee, 2018). Download this form from" the page URL. The checklist text could not be extracted because it is mostly images. The book excerpt PDF (3 MB) was not read.
  - Free to download is not a reuse license. The module copies no text, layout, form or diagram from these PDFs. Only ideas and facts are used, written in our own words. Anything more needs written permission from the author, through the contact form on her site.
  - Only the ideas are used: retrieval practice, spaced repetition, interleaving, chunking, focused and diffuse modes, and the Pomodoro technique.
  - No text, diagrams, name or branding from the source is used. The book is cited as "inspired by" at most.
  - The license of every content source is verified before anything is bundled.

## 2. Navigation
The design follows the user's whiteboard sketch. It has three levels.

1. **Domain map.** Floating orbs (History, Maths, Software), each with an XP ring. The user pans and rotates the map. Tapping an orb makes the camera fly in.
2. **Wheel.** The domain becomes a circle split into sectors (Algebra, Theorems, and so on).
   - Each sector shows mastery as a fill level, and a decay ring when reviews are overdue.
   - Deeper levels (for example IT > Engineering > AI) are outer rings, as in a sunburst chart.
   - Tapping a sector with children re-centers the wheel on it.
   - A breadcrumb and the back gesture go up one level.
   - Tapping a leaf sector opens the detail screen.
3. **Detail screen.** Contents and Quizzes are on the left, XP on the right, and a summary of the skill at the bottom. The layout is portrait on a phone:

```
┌──────────────────────────┐
│ Algebra   Lv 3  ▓▓▓░ XP  │
├──────────────────────────┤
│ [Contents] [Quizzes]     │
│  • Linear equations  ✓   │
│  • Factorising       ◐   │
│  • Quadratics        🔒  │
│  [Review 12 due] [Quiz]  │
├──────────────────────────┤
│ Summary (pull up)        │
│ Sources · licence        │
└──────────────────────────┘
```

### Rendering decision
- v1 uses Compose Canvas with a perspective projection. Spheres are drawn as shaded circles scaled by depth. Dragging rotates the map, and layers move with parallax.
- Compose Canvas adds no native library. The APK already carries the LiteRT-LM and Ink natives (see the comment in `app/build.gradle.kts`). Canvas screens are also testable with Roborazzi.
- The map needs an accessible list view for TalkBack and a reduced-motion setting.
- If v1 does not fit (frame rate with many nodes, readability, feel), the renderer is replaced with a real 3D engine (Filament or SceneView). The tree data and the navigation state stay the same, so only the renderer changes.
- v1 acceptance check: smooth scrolling and rotation with 200 nodes on the target phone (Galaxy S23). If it fails, move to real 3D. The 200-node threshold is a starting value to confirm.

## 3. Learner profiles
- A learner profile has a name, avatar, level (school grade), its own skill trees, XP, streak, review history and setting overrides. Example: the user learns their own fields, and a family member follows a school-subject track.
- A learner profile is separate from the encrypted "My details" profile used for PDF forms. An optional link between the two is possible.
- A profile picker opens with Learn. Switching profiles needs no password.
- A parent PIN (or the phone's biometric prompt) is needed to:
  - open a profile marked adult,
  - change a child's settings,
  - delete a profile.
- Child profile defaults: module on-device only, simpler explanations, a daily time cap, no URL import, and generated cards reviewed by a parent.
- Later: move a profile or tree to another family phone through Household sync (Nearby Connections). The first version keeps all profiles on one phone, plus backup.

## 4. Curriculum systems
The first curriculum system is the French one. Other systems can be added later.

- French system: école élémentaire (cycles 2 and 3), collège (cycle 4) and lycée. Subjects are domains and chapters are skills.
- A curriculum system is a "curriculum pack": a JSON file in assets with an id, country, language, levels (grades and cycles), subjects, and skills with prerequisites and suggested difficulty levels. Adding another country means adding a pack, with no code change.
- Example of the JSON shape (abridged):

```json
{
  "id": "fr-education-nationale",
  "country": "FR",
  "language": "fr",
  "levels": [
    { "id": "cycle4-5e", "label": "5e", "cycle": 4 }
  ],
  "subjects": [
    { "id": "maths", "title": "Mathématiques" }
  ],
  "skills": [
    {
      "id": "maths-equations-linear",
      "subject": "maths",
      "level": "cycle4-5e",
      "title": "Équations du premier degré",
      "prerequisites": ["maths-expressions-literal"],
      "difficulty": ["recognition", "recall"]
    }
  ]
}
```

- A pack ships structure only (titles and prerequisites), not textbook text, until the license of each source is verified (official programmes, open textbooks).
- Candidate open sources to verify:
  - Wikipedia (CC BY-SA)
  - OpenStax (CC BY)
  - MDN (CC BY-SA)
  - MIT OpenCourseWare (CC BY-NC-SA, non-commercial)
- The license is stored on every source and shown in the UI.

## 5. Language of a field
- Each field (domain tree) has a content language, French or English. The user chooses it and can change it later.
- When the user changes the language, or imports a source in the other language, the AI proposes translations of titles, summaries, cards and quizzes.
- Nothing is applied until the user verifies it. A side-by-side review shows the original and the translation. Each item is accepted, edited or rejected, and "accept all" is available.
- The original is always kept. A translated card links to its original (`translation_of`). Only accepted translations enter review sessions. Review history is kept per card version.
- Translation uses the "Card and quiz generation" step provider and obeys the privacy rules in section 6.

## 6. Module settings
Settings > Modules > Learn > Settings is a separate screen with its own keys and its own provider for each step. It does not read or change the settings of Notes, Forms or Expenses, except as stated below.

### Steps and recommended defaults

| Step | Recommended default |
| --- | --- |
| Card and quiz generation | Cheap cloud model through OpenRouter or Gemini, small tier from `CloudRecommended.kt`. On-device Gemma when installed and the profile is a child. |
| Document reading | On-device if a Gemma model is installed, otherwise cloud. |
| Answer grading | On-device. |
| Tree scaffolding | Cloud (rare and quality-sensitive). |
| Tutor and hint | Same as grading. |
| Translation | Same as generation. |
| Embeddings | Off. Optional de-duplication. |

### Providers and keys
- Providers: on-device Gemma models (managed in the existing AI models screen), OpenRouter (with its model browser), OpenAI and Gemini. An optional custom OpenAI-compatible endpoint is a later addition.
- Model names are not fixed here. They are checked against `CloudRecommended.kt` when building.
- Keys are stored under separate aliases in `SecretStore` and are never backed up. A "Copy keys from Notes" button saves retyping.

### Privacy
- The module has its own on-device-only setting with three values:
  - Follow app setting (default for adult profiles)
  - On-device only (default for child profiles)
  - Allow cloud
- The module's value takes precedence over the global "Privacy: on-device only" switch, in both directions. It applies only to the Learn module and never changes the behavior of Notes, Forms or Expenses.
- Choosing "Allow cloud" while the global switch is on requires a confirmation dialog. The dialog names what is sent and to whom.
- Before the first cloud use, a dialog shows what is sent, to whom, and the estimated cost (existing pattern).

### Learning defaults

| Setting | Adult | Child |
| --- | --- | --- |
| Target retention | 90% | 90% |
| New cards per day | 10 | 5 |
| Max reviews per day | 100 | 40 |
| Session length | 25 min | 15 min |
| Interleaving | On, mix of 3 sibling skills | On, mix of 2 |
| Quiz size | 10 | 8 |
| Difficulty | Auto | Auto |
| Generated cards | Reviewed before going live | Reviewed by a parent |
| Reminders | Off until enabled | Off until enabled |
| Streak freeze | 1 per week | 2 per week |

## 7. Learning engine and gamification
- **Active recall.** The answer stays hidden until the user commits.
- **Scheduling.** FSRS. The reference algorithm is ported, or a library is used after its license and current version are verified. Each card stores stability, difficulty, due date and lapses.
- **Interleaving.** The session builder mixes cards from 2 to 4 sibling skills. The mix grows with level.
- **Chunking.** Each skill has 5 to 9 atomic cards. A skill is mastered when its chunk is stable. Mastery unlocks the parent skill.
- **Difficulty levels.**
  - Recognition (multiple choice)
  - Recall (free text)
  - Apply (scenario)
  - Transfer (new context)

  A level unlocks on a success rate and a minimum stability. The values are to be tuned.
- **Confidence.** The user rates confidence before seeing the answer. Overconfident misses show a calibration note.
- **Focused and diffuse modes.** Sessions end with a break prompt. A bonus rewards reviewing the next day.
- **XP.** Each review earns XP weighted by difficulty level and by how overdue the card was. Repeating the same quiz on the same day gives diminishing XP, so retention earns more than grinding.
- **Levels and streaks.** Skill levels run from 0 to 5. Streaks are forgiving and use freezes.
- **Badges and boss quizzes.** Badges cover calibration accuracy, interleaved sessions and comebacks. Boss quizzes cover a whole subtree.
- Scheduling and XP are plain Kotlin with no AI calls. They are fully unit-testable on the JVM.

## 8. Ideas taken from the source review
These are general learning-science ideas. The sentences below are original, and the PDFs were used for review only. Each idea maps to a feature.
- **Rereading and highlighting are weak, active recall works.** The contents view nudges the user to start a quiz after a long read with no quiz. There is no highlight tool.
- **Glancing at a solution is not understanding.** A worked example is shown only after the user attempts the problem. The "Apply" level hides the solution until an attempt is submitted.
- **Cramming does not build lasting memory, and sleep consolidates it.** The next-day review bonus (section 7) covers this. A "shutdown time" reminder is added, off by default.
- **Practice what is hardest.** The session builder weights lapsed and low-stability cards up. A "hard first" option puts the hardest skill first, on by default for adults.
- **Preview before study.** A "preview" step shows the headings and the generated summary of a source before its cards are created.
- **Clear up points of confusion.** An "I don't get this" button on a card flags it and opens the tutor and hint step.
- **Teaching someone else.** A "teach-back" prompt asks the user to explain a skill in their own words. The grading step marks it, on-device by default.
- **Focus sessions with a counter (Pomodoro).** Session length already covers the focus session. A per-day session counter is added.
- **Study in different places, and record what was new versus recalled.** An optional daily learning log, our own design and not the journal form, holds: what I learned today, what I recalled, sessions done, sleep hours and an optional place. It is stored per profile and never sent to a cloud provider.
- **Study groups help only if they study.** An optional family challenge runs between profiles on the same phone. It is a shared quiz with no chat.

## 9. Content ingestion
- Inputs: share a PDF, image or text to Learn, pick a file, scan with the camera (reuse the M3 camera code), or paste a URL.
- Learn reuses `PdfImporter` and `PdfEngine`. Known limit: Android 14 has no PDF text layer, so PDFs are read as scans there.
- URLs: the app fetches the page and extracts the main text (Jsoup plus a readability-style pass). It respects robots.txt. The privacy setting and child profiles can block URL import.
- Pipeline: extract, clean, split by heading, propose atomic facts, generate cards and quizzes, review screen.
- Every card keeps a citation to its source passage. The model is told not to add facts absent from the source.
- Scaffolding for a new field: the model proposes a tree (skills, prerequisites, 3 to 4 levels) and reusable sources. The user approves before anything is created.
- Uploads stay on the phone. Derived cards keep a citation. Source text is not republished.

## 10. Data model
Tables of `LearnDatabase`:
- `learner_profile`
- `domain`
- `skill` (`parent_id`, prerequisites, `profile_id`, `language`)
- `source` (type, uri, license)
- `card` (`translation_of`, status)
- `review_state` (FSRS fields)
- `review_log`
- `quiz_attempt`
- `xp_event`
- `badge`
- `learn_settings`
- `curriculum_pack_ref`

## 11. Build order
1. Module shell, learner profiles, Learn settings, empty database.
2. Cards, FSRS, review sessions, XP (flat skill list).
3. Detail screen (Contents, Quizzes, XP, Summary).
4. Ingestion (PDF, text, URL, camera) with the review screen.
5. Wheel navigation, then the domain map (Compose Canvas).
6. Interleaving and difficulty levels, teach-back, the "I don't get this" button and the "hard first" option.
7. Curriculum pack (French), tree scaffolding, field language and translation with verification, parent PIN, backup integration.
8. Badges, boss quizzes, daily learning log, family challenge, accessibility list view, polish. Decide here whether to move to real 3D.

## 12. Risks and not verified

### Risks
- LLM cards can be wrong. Mitigation: citation plus user review.
- Translation can change meaning. Mitigation: verification is mandatory.
- Large trees are hard to navigate in 3D. Mitigation: search and "jump to skill".
- XP farming. Mitigation: retention-weighted XP.

### Not verified
- The book excerpt PDF and the checklist PDF were not read in full. No reuse license exists on the page or in the three PDFs read.
- The licenses of all sources listed in section 4.
- The license of the FSRS library.
- Current model names.
- The performance of Compose Canvas with 200 nodes.
- Any on-device behavior.
