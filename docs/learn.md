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
- Child profile defaults: module on-device only, simpler explanations, a daily time cap of 30 minutes (confirmed by the user, and editable by a parent), no URL import, and generated cards reviewed by a parent.
- Later: move a profile or tree to another family phone through Household sync (Nearby Connections). The first version keeps all profiles on one phone, plus backup.

## 4. Curriculum systems
Nothing is assumed about the curriculum of a child or of the user. A profile starts with no curriculum. The user, a parent or a tutor provides the proper one.

- The French pack (`fr-education-nationale`) is an indicative example only. It covers école élémentaire (cycles 2 and 3), collège (cycle 4) and lycée, with subjects as domains and chapters as skills. It is labelled "Indicative example" in the UI and in its JSON (`meta.kind` is `indicative-example`). It is not the French system and it is not official.
- The curriculum of a profile comes from one of these sources. The user picks one on the Curriculum screen of the profile:
  - (a) A pack file that the user, a parent or a tutor imports. The file is JSON, checked by the same validator as the bundled pack, and kept in app-private storage. Every error is shown with the skill it concerns.
  - (b) A document that the tutor or the school provided, such as a programme, the table of contents of a textbook or a teacher's list. The AI proposes a tree from the text of that document. The user edits it and approves it. Nothing is created before approval (R43.2).
  - (c) Manual creation and editing of domains, skills and prerequisites, starting from an empty tree.
  - (d) Optionally, a copy of the bundled indicative example as a starting point. The copy is edited like any other tree.
- Other education systems are added by importing packs, not by code. A tutor can export an approved tree as a pack file and share it.
- A curriculum pack is a JSON file with an id, country, language, levels (grades and cycles), subjects, and skills with prerequisites and suggested difficulty levels. Bundled examples are in assets. Imported packs are in `files/learn/curriculum/user/` with an id that cannot match a bundled id.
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

- The bundled example is project-written and contains only titles, cycle and grade, subject, prerequisites and suggested difficulty. No text is copied from the official programmes. The reuse terms of the official programmes are not verified (section 12). To settle them, the user reads the "mentions légales" of the site in a browser and pastes the licence wording here. The spec is then updated.
- Candidate open sources. Licences read on the review date are in section 12:
  - Wikipedia (CC BY-SA, verified)
  - MDN (CC BY-SA 2.5 or later for prose, verified)
  - MIT OpenCourseWare (CC BY-NC-SA 4.0, non-commercial, verified)
  - OpenStax (each book carries its own licence. CC BY-NC-SA 4.0 for the six book repositories read, other books not checked)
  - Eduscol and education.gouv.fr programmes (not verified, section 12)
- The license is stored on every source and shown in the UI.
- The review date is 2027-01-01. "The review date" in this file always means this date.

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
| Card and quiz generation | Cheap tier through OpenRouter (`qwen/qwen3.7-flash` or `google/gemini-2.5-flash-lite`). On-device Gemma for child profiles and when "on-device only" applies. |
| Document reading | Image-capable cheap model (same two ids, both accept text and image input). On-device Gemma when installed and "on-device only" applies. |
| Answer grading | Cheap tier, or on-device Gemma when "on-device only" applies. |
| Tree scaffolding | Higher quality tier (`google/gemini-3.6-flash`). Rare and quality-sensitive. |
| Tutor and hint | Same as grading. |
| Translation | Cheap tier, same as generation. |
| Embeddings | Off. Optional de-duplication. |

### Providers and keys
- Providers: on-device Gemma models (managed in the existing AI models screen), OpenRouter (with its model browser), OpenAI and Gemini. An optional custom OpenAI-compatible endpoint is a later addition.
- The Learn module never hard-codes a single model id. It reads the list at run time through the existing OpenRouter model browser. `CloudRecommended.kt` holds the recommended ids per step, with the review date in a comment. Section 14 has the data.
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
| Daily time cap | None | 30 min (confirmed) |

## 7. Learning engine and gamification
- **Active recall.** The answer stays hidden until the user commits.
- **Scheduling.** FSRS-6, implemented in our own Kotlin code (section 13). Each card stores stability, difficulty, due date and lapses.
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
- Scaffolding for a new field or from a document of the tutor or school (section 4, source b): the model proposes a tree (skills, prerequisites, 3 to 4 levels) and reusable sources. When the tree comes from a document, the model adds no structure beyond what the document says. The user edits and approves before anything is created. The step goes through `LearnAiGate` like every other Learn AI call.
- Uploads stay on the phone. Derived cards keep a citation. Source text is not republished.

## 10. Data model
Tables of `LearnDatabase`:
- `learner_profile`
- `domain`
- `skill` (`parent_id`, prerequisites, `profile_id`, `language`)
- `source` (type, uri, `license_id`, `attribution`, `retrieved_on`, `changed_note`, `share_alike`, `non_commercial`; see section 12)
- `card` (`translation_of`, status)
- `review_state` (FSRS fields)
- `review_log`
- `quiz_attempt`
- `xp_event`
- `badge`
- `learn_settings`
- `curriculum_pack_ref`

## 11. Build order
1. Module shell, learner profiles, Learn settings, empty database. Includes the FSRS-6 Kotlin port with reference-value tests, and the licence notice entries (section 13).
2. Cards, FSRS review sessions, XP (flat skill list).
3. Detail screen (Contents, Quizzes, XP, Summary).
4. Ingestion (PDF, text, URL, camera) with the review screen. Includes the source licence fields and the attribution display (section 12).
5. Wheel navigation, then the domain map (Compose Canvas).
6. Interleaving and difficulty levels, teach-back, the "I don't get this" button and the "hard first" option.
7. Curriculum import (user or tutor packs, proposal from a document, manual editing, an indicative French example), tree scaffolding, field language and translation with verification, parent PIN, backup integration.
8. Badges, boss quizzes, daily learning log, family challenge, accessibility list view, polish. Decide here whether to move to real 3D.

## 12. Content licences and attribution
The licences below were read on the review date (2027-01-01) on the sites themselves.

### Verified
- **Wikipedia** (page "Wikipedia:Reusing Wikipedia content"). Text is CC BY-SA, and GFDL for older text. Reuse needs a link or URL to the page (or an author list), a licence notice with a link to https://creativecommons.org/licenses/by-sa/4.0/, an indication of changes, and modified or added material licensed CC BY-SA 4.0 or later. Media files carry their own licence on their own page and are checked one by one. The page says the reuser is responsible for checking how a licence applies.
- **MDN Web Docs** (page "Attributions and copyright licensing"). Documentation is CC BY-SA 2.5 or any later version. The attribution format is: "Title" by Mozilla Contributors, licensed under CC-BY-SA 2.5, with a link to the page and a note of changes. Code samples added on or after 2010-08-20 are CC0. Older ones are MIT. The page says there is currently no way to tell which applies, so MDN code samples are never copied into cards. Mozilla logos and trademarks are not licensed.
- **MIT OpenCourseWare** (Privacy and terms of use, last updated 2026-08-11 per the page). CC BY-NC-SA 4.0. Non-commercial is judged by the use, not the user. Selling or profiting from OCW material or derivatives is prohibited. The MIT name and logos may not be used. The page also states an AI rule: content may be used to train or improve AI models if attribution, non-commercial use and share-alike are respected.

### Not verified
- **Eduscol and education.gouv.fr** (French programmes). Checked on 2027-01-01, second check.
  - www.education.gouv.fr is reachable through the sandbox proxy. The site's own Cloudflare protection answers HTTP 403 with a "Sorry, you have been blocked" page to the sandbox, so allowlisting does not help. It stays not verified.
  - eduscol.education.fr timed out after 40 s on every attempt (three checks over the session), also on /mentions-legales. Not verified.
  - data.education.gouv.fr, www.data.gouv.fr, www.etalab.gouv.fr, www.legifrance.gouv.fr and eduscol.education.gouv.fr did not answer (not in the allowlist or blocked). They were not read.
  - Consequence: the bundled indicative example holds only titles, cycle and grade, subject, prerequisites and suggested difficulty written by the project, with no text copied from official programmes. The user can read the "mentions légales" of the site in a browser and paste the licence wording. The spec is then updated.

### Partly verified
- **OpenStax.** The LICENSE file of six book repositories on GitHub was read through raw.githubusercontent.com. Each is "Attribution-NonCommercial-ShareAlike 4.0 International": osbooks-college-algebra-bundle, osbooks-biology-bundle, osbooks-chemistry-bundle, osbooks-university-physics-bundle, osbooks-prealgebra-bundle and osbooks-contemporary-math. The README of osbooks-college-algebra-bundle states that College Algebra 2e, Precalculus 2e, Algebra and Trigonometry 2e and College Algebra with Corequisite Support 2e are available under CC BY-NC-SA. The openstax.org pages return no readable licence text (client-side rendering). OpenStax books are therefore not assumed to be CC BY. The licence is read per book and stored in the `source` row. OpenStax material is treated as CC BY-NC-SA (non-commercial, share-alike) unless the book's own page shows a less restrictive licence. Other OpenStax books were not checked.

### Design consequences
- Every `source` row stores: licence id (for example `CC-BY-SA-4.0`, `CC-BY-NC-SA-4.0`, `unknown`), attribution text, URL, retrieval date, a "changed" note, a `share_alike` flag and a `non_commercial` flag.
- The card detail screen shows the attribution and licence.
- Cards from unknown-licence sources are private to the profile and cannot be exported.
- No third-party text is bundled in the repository. Content is fetched at run time and stored on the phone with its citation, so the repository licence does not have to match CC BY-SA or CC BY-NC-SA. The bundled curriculum example contains only titles and prerequisites written by the project. A pack imported by the user or tutor is their own file and stays on the phone.
- Exported decks from CC BY-SA or CC BY-NC-SA sources carry the same licence and the attribution list.
- MDN code samples are never copied into cards. MDN prose is allowed with attribution.
- OCW-derived cards are flagged non-commercial. OpenStax-derived cards are flagged non-commercial and share-alike unless the book's own licence says otherwise.

## 13. Scheduler: FSRS-6
Source: the awesome-fsrs README and the LICENSE files of the open-spaced-repetition repositories, read on the review date.

- FSRS-6 is the current version used by the apps in the list. It has 21 default parameters and a default desired retention of 90% (0.9). Ratings are Again, Hard, Good and Easy. One listed app mentions FSRS-7 through ts-fsrs. It is not adopted here.
- Licences:
  - fsrs-rs: BSD-3-Clause (Copyright 2023 Open Spaced Repetition).
  - py-fsrs: MIT (2022).
  - ts-fsrs: MIT (2026).
  - FSRS-Kotlin (v6, listed in awesome-fsrs): its README says MIT, but the repository has no LICENSE file (LICENSE, LICENSE.md, LICENSE.txt, license and COPYING all return 404). Its code is not copied.
- Decision: write our own Kotlin implementation of the FSRS-6 scheduler from the py-fsrs (MIT) or fsrs-rs (BSD-3-Clause) algorithm. Keep the copyright and licence notice, and add it to the third-party licences (`app/src/main/assets/licenses` and the README "Third-party licences" section).
- Tests: JVM unit tests verify the port against reference values produced by py-fsrs. This replays recorded reference outputs, the same approach as other apps in the list.
- Settings: desired retention 0.9, four ratings, optional fuzz, configurable maximum interval. Same-day short-term scheduling is optional and is a setting.
- No optimizer in v1. An on-device optimizer that fits the 21 weights after enough reviews is a later option.

## 14. Cloud models
Sources: the OpenRouter `/api/v1/models` list (489 models on the review date) and the Gemini API pages https://aistudio.google.com/docs/pricing and https://aistudio.google.com/docs/models, read on the review date. Prices are in USD per million tokens, input / output. Model ids and prices are a snapshot of the review date.

| Tier | Model id | Price | Notes |
| --- | --- | --- | --- |
| Free | `google/gemma-4-26b-a4b-it:free`, `google/gemma-4-31b-it:free` | 0 | Text, image and video input, 262,144 context. Free-tier limits were not read. |
| Cheap, text and image | `qwen/qwen3.7-flash` | 0.03 / 0.13 | 1M context |
| | `qwen/qwen4-35b-a3b` | 0.02 / 0.15 | Open weight |
| | `mistralai/mistral-5-nano` | 0.042 / 0.12 | |
| | `google/gemma-3-4b-it` | 0.04 / 0.05 | |
| | `google/gemini-2.5-flash-lite` | 0.10 / 0.40 | Cheapest non-preview Gemini listed |
| | `anthropic/claude-haiku-5.5` | 0.10 / 0.50 | |
| Cheap, text only | `meta-llama/llama-3.1-8b-instruct` | 0.02 / 0.04 | |
| | `mistralai/mistral-nemo` | 0.029 / 0.03 | |
| Higher quality | `google/gemini-3.6-flash` | 1.50 / 7.50 | Tree scaffolding |
| | `google/gemini-3-flash-preview` | 0.50 / 3.00 | Preview |

- Worked cost estimate. Assumption: a 50-page PDF is about 25,000 input tokens and 8,000 output tokens. With `qwen/qwen3.7-flash` it costs about $0.0018. With `google/gemini-2.5-flash-lite` it costs about $0.0057.
- Defaults per step are in section 6. Generation, translation, grading and hints use the cheap tier. Document reading uses an image-capable cheap model. Tree scaffolding uses the higher quality tier. On-device Gemma serves child profiles and the "on-device only" case.
### Gemini API direct
Paid-tier prices from aistudio.google.com/docs/pricing (ai.google.dev redirects there). Input / output, USD per million tokens.

| Model id | Input / output | Notes |
| --- | --- | --- |
| `gemini-2.5-flash-lite` | 0.10 / 0.40 | Audio input 0.30 |
| `gemini-3.1-flash-lite` | 0.25 / 1.50 | Audio input 0.50 |
| `gemini-3.5-flash-lite` | 0.30 / 2.50 | |
| `gemini-3-flash-preview` | 0.50 / 3.00 | Audio input 1.00 |
| `gemini-3.6-flash`, `gemini-3.8-flash` | 1.50 / 7.50 | 0.75 / 3.75 through 2026-12-31, 1.50 / 7.50 from 2027-01-01 |

- Text, image and video input share one price. Audio input is priced separately where shown.
- A free tier exists for several of these models. Its limits and its data-use terms were not read.
- The direct prices of `gemini-2.5-flash-lite`, `gemini-3.1-flash-lite`, `gemini-3.5-flash-lite`, `gemini-3-flash-preview` and `gemini-3.6-flash` match the OpenRouter prices above. OpenRouter adds no price difference for these models.
- The models page also lists `gemini-3.5-transcribe` (speech to text). Learn v1 does not need it.
- The recommended cheap default is unchanged: `qwen/qwen3.7-flash` through OpenRouter, or `gemini-2.5-flash-lite` direct.

### OpenAI
OpenAI model ids and prices: skipped by decision. OpenAI models are reached through OpenRouter, whose list and prices are verified. Direct OpenAI stays an allowed provider in the settings, with model ids typed by the user.

## 15. Risks and not verified

### Risks
- LLM cards can be wrong. Mitigation: citation plus user review.
- Translation can change meaning. Mitigation: verification is mandatory.
- Large trees are hard to navigate in 3D. Mitigation: search and "jump to skill".
- XP farming. Mitigation: retention-weighted XP.

### Not verified
- The book excerpt PDF and the checklist PDF were not read in full. No reuse license exists on the page or in the three PDFs read.
- The reuse terms of Eduscol and education.gouv.fr (section 12). Allowlisting does not help: www.education.gouv.fr blocks the sandbox with HTTP 403 (Cloudflare), and eduscol.education.fr times out. The pack avoids the question by copying no official text.
- OpenAI model ids and prices: skipped by decision. OpenAI models are reached through OpenRouter, whose list and prices are verified.
- OpenStax books other than the six repositories read. The Gemini free-tier limits and data-use terms.
- The performance of Compose Canvas with 200 nodes.
- Any on-device behavior.

### Snapshot
- Model ids and prices are a snapshot of the review date (2027-01-01). Gemini direct prices were read on the same date, and the 3.6 and 3.8 flash prices changed on 2027-01-01. Licences of Wikipedia, MDN, MIT OpenCourseWare and the six OpenStax repositories, and the FSRS licences, were read on the same date and can change.
