package com.example.data.local

import com.example.data.model.CollectionFolder
import com.example.data.model.StarredRepo
import com.example.data.model.VaultLibrarySnapshot

object SampleStarsProvider {

    val defaultCollections = listOf(
        CollectionFolder(id = "col_android", name = "Android & Kotlin", iconName = "code"),
        CollectionFolder(id = "col_devtools", name = "Dev Tools", iconName = "terminal"),
        CollectionFolder(id = "col_design", name = "Design Systems", iconName = "palette")
    )

    val sampleRepos = listOf(
        StarredRepo(
            id = 1001L,
            fullName = "android/compose-samples",
            name = "compose-samples",
            owner = "android",
            description = "Official Jetpack Compose samples showcasing Material 3, adaptive layouts, and animations.",
            htmlUrl = "https://github.com/android/compose-samples",
            language = "Kotlin",
            stargazersCount = 19840,
            githubTopics = listOf("android", "jetpack-compose", "material3"),
            updatedAt = "2026-11-18T14:22:00Z",
            starredOrderIndex = 0,
            aiSummary = "Curated official Jetpack Compose reference apps covering adaptive layouts, state management, and Material 3.",
            aiTags = listOf("jetpack-compose", "material3", "reference"),
            customTags = listOf("android-ui"),
            collectionId = "col_android",
            personalNote = "Check JetNews and Crane for adaptive NavigationRail patterns.",
            isAiAnalyzed = true
        ),
        StarredRepo(
            id = 1002L,
            fullName = "astral-sh/ruff",
            name = "ruff",
            owner = "astral-sh",
            description = "An extremely fast Python linter and code formatter, written in Rust.",
            htmlUrl = "https://github.com/astral-sh/ruff",
            language = "Rust",
            stargazersCount = 34210,
            githubTopics = listOf("python", "linter", "formatter", "rust"),
            updatedAt = "2026-11-26T09:40:00Z",
            starredOrderIndex = 1,
            aiSummary = "Drop-in replacement for Flake8, Black, and isort written in Rust—runs 10–100x faster on CI.",
            aiTags = listOf("linter", "python-tooling"),
            customTags = listOf("cli"),
            collectionId = "col_devtools",
            personalNote = "Great pyproject.toml defaults for new backend scripts.",
            isAiAnalyzed = true
        ),
        StarredRepo(
            id = 1003L,
            fullName = "huggingface/transformers",
            name = "transformers",
            owner = "huggingface",
            description = "State-of-the-art Machine Learning for PyTorch, TensorFlow, and JAX with thousands of pretrained models.",
            htmlUrl = "https://github.com/huggingface/transformers",
            language = "Python",
            stargazersCount = 136500,
            githubTopics = listOf("nlp", "deep-learning", "pytorch", "llm"),
            updatedAt = "2026-11-28T18:10:00Z",
            starredOrderIndex = 2,
            aiSummary = null,
            aiTags = emptyList(),
            customTags = listOf("ml", "inference"),
            collectionId = null,
            personalNote = "",
            isAiAnalyzed = false
        ),
        StarredRepo(
            id = 1004L,
            fullName = "shadcn-ui/ui",
            name = "ui",
            owner = "shadcn-ui",
            description = "Beautifully designed components that you can copy and paste into your apps. Accessible. Customizable.",
            htmlUrl = "https://github.com/shadcn-ui/ui",
            language = "TypeScript",
            stargazersCount = 78150,
            githubTopics = listOf("react", "tailwind", "components", "design-system"),
            updatedAt = "2026-11-21T11:05:00Z",
            starredOrderIndex = 3,
            aiSummary = "Copy-pasteable accessible React component primitives built on Radix UI and Tailwind CSS.",
            aiTags = listOf("design-system", "components", "accessibility"),
            customTags = emptyList(),
            collectionId = "col_design",
            personalNote = "",
            isAiAnalyzed = true
        ),
        StarredRepo(
            id = 1005L,
            fullName = "ggml-org/llama.cpp",
            name = "llama.cpp",
            owner = "ggml-org",
            description = "LLM inference in C/C++ with minimal setup and state-of-the-art performance across hardware.",
            htmlUrl = "https://github.com/ggml-org/llama.cpp",
            language = "C++",
            stargazersCount = 71840,
            githubTopics = listOf("llm", "cpp", "quantization", "edge-ai"),
            updatedAt = "2026-11-27T21:30:00Z",
            starredOrderIndex = 4,
            aiSummary = "Runs quantized local LLMs efficiently on CPU, Metal, and Vulkan without Python dependencies.",
            aiTags = emptyList(),
            customTags = emptyList(),
            collectionId = null,
            personalNote = "Compare Q4_K_M memory footprint on mobile.",
            isAiAnalyzed = true
        )
    )

    fun initialSnapshot(): VaultLibrarySnapshot = VaultLibrarySnapshot(
        schemaVersion = 1,
        repos = sampleRepos,
        collections = defaultCollections,
        hasRealSyncOccurred = false,
        isPreviewDismissed = false,
        lastSyncedAt = null
    )
}
