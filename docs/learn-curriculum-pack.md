# Curriculum pack format

A curriculum pack is one JSON file. Bundled examples are in `app/src/main/assets/learn/curriculum/`. A user, parent or tutor imports their own packs, which are stored in `files/learn/curriculum/user/`. Adding an education system means importing a file. No code changes. Nothing is assumed about the curriculum of a profile. The loader is `CurriculumPackLoader` in `dev.pfongkye.ideas.learn.curriculum`. See `docs/learn.md` section 4 for the intent and section 12 for licences.

## Shape

```json
{
  "meta": {
    "note": "Project-written structure, not a copy of official programmes.",
    "source": "project-written",
    "kind": "indicative-example",
    "attribution": "project-written",
    "reviewStatus": "needs-human-review"
  },
  "id": "fr-education-nationale",
  "schemaVersion": 1,
  "country": "FR",
  "language": "fr",
  "name": { "fr": "Système éducatif français", "en": "French education system" },
  "levels": [
    { "id": "5e", "label": "5e", "stage": "college", "cycle": 4, "order": 7 }
  ],
  "subjects": [
    { "id": "math", "title": { "fr": "Mathématiques", "en": "Mathematics" } }
  ],
  "skills": [
    {
      "id": "fr.math.c4.equations",
      "subject": "math",
      "parent": "fr.math.c4.geometry",
      "level": "5e",
      "levelTo": "4e",
      "title": { "fr": "Équations du premier degré, premiers pas", "en": "First-degree equations, first steps" },
      "prerequisites": ["fr.math.c4.literal"],
      "difficulty": ["recall", "apply"],
      "tags": ["algebra"]
    }
  ]
}
```

| Field | Required | Notes |
| --- | --- | --- |
| `meta.note`, `meta.source`, `meta.attribution` | yes | Says where the structure comes from. The French pack uses `project-written`. `meta.reviewStatus` and `meta.kind` are optional. `kind` is `indicative-example` for a bundled example and absent or `user` for a pack of the user or tutor. |
| `id`, `country`, `language` | yes | `language` is the pack language. Every title must exist in it. |
| `schemaVersion` | yes | Only `1` is supported. Other values are rejected. |
| `name` | yes | Map of language code to name. |
| `levels` | yes | `id`, `label`, integer `order`. `stage` and `cycle` are optional. A level is chosen by id or label. |
| `subjects` | yes | `id` and `title` map. |
| `skills[].id` | yes | Unique. Stable, for example `fr.math.c4.equations`. |
| `skills[].subject` | yes | A subject id. |
| `skills[].level`, `levelTo` | `level` yes | Inclusive level range. `levelTo` defaults to `level`. |
| `skills[].title` | yes | Map of language code to title. The pack language is required. Add `en` for an English title. |
| `skills[].parent` | no | A skill of the same subject, used for grouping. |
| `skills[].prerequisites` | no | Skill ids. |
| `skills[].difficulty` | no | Any of `recognition`, `recall`, `apply`, `transfer`. |
| `skills[].tags` | no | Free strings. |

## Validation

`CurriculumPackLoader.parse` collects all errors and throws `CurriculumPackException` with one message per problem, for example `Skill 'a': missing prerequisite 'ghost'`, `Prerequisite cycle: a -> b -> a`, `Parent cycle: ...`, `Duplicate skill id 'a'`, `Skill 'a': unknown subject 'x'`, `Skill 'a': unknown parent 'x'`, `Skill 'a': missing title in pack language 'fr'` and `Unsupported schema version 2, supported version is 1`.

## Using a pack

`CurriculumPack.flatten("5e", setOf("math"))` returns a flat `List<FlatSkill>` for that level and those subjects (all subjects if the set is empty). Parents come before children. Prerequisites inside the selection are in `prerequisiteIds`, others in `outsidePrerequisiteIds`. A parent outside the selection becomes null. `FlatSkill` has no database dependency.

## French pack (indicative example)

The French pack is an indicative example, not the French system. Its `meta.kind` is `indicative-example` and the UI labels it. It can be copied and edited as a starting point.

`fr-education-nationale.json` covers école élémentaire (cycles 2 and 3), collège (cycle 4) and lycée (seconde, première, terminale, general track). Subject ids: `math`, `french`, `histgeo`, `svt`, `physchem`, `techno`, `english`. Skill ids are `fr.<subject>.<cycle>.<slug>` with cycle keys `c2`, `c3`, `c4`, and `l2`, `l1`, `lt` for seconde, première and terminale.

The structure is written by the project and is not a copy of the official programmes, which were not read. It needs a human review for pedagogical accuracy and alignment with the official programmes.
