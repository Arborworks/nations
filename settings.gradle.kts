rootProject.name = "nations"

// The mod compiles against arbor's api from a checkout of arbor (a composite build), so there is
// nothing to publish: -ParborRepo=PATH or ARBOR_REPO=PATH, default ../arbor next to this repo.
val arborRepo = providers.gradleProperty("arborRepo").orNull ?: System.getenv("ARBOR_REPO")
    ?: "../arbor"
includeBuild(arborRepo)
