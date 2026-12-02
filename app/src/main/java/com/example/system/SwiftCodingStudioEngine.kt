package com.example.system

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.data.model.SwiftCodeFile
import com.example.data.model.SwiftCodeLanguage
import com.example.data.model.SwiftCodeProject
import com.example.data.model.SwiftCodeRevision
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * SWIFT 3.0 Coding Studio Engine.
 * Supports all 19 languages, multi-file project scaffolds, revision snapshots with diff summaries,
 * `.zip` workspace export, and isolated Android sandbox execution for Web (HTML/CSS/JS) and SQL (SQLite).
 */
object SwiftCodingStudioEngine {

    fun scaffoldProject(
        title: String,
        language: SwiftCodeLanguage,
        description: String = "",
        linkedThreadId: String? = null
    ): SwiftCodeProject {
        val cleanTitle = title.trim().ifBlank { "${language.displayName} Starter" }
        val slug = cleanTitle.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "swift_project" }

        val files = buildStarterFiles(slug, cleanTitle, language, description)
        val rev = SwiftCodeRevision(
            label = "v1 · Initial Scaffold",
            summary = "Created ${files.size} ${language.displayName} project files",
            files = files
        )
        return SwiftCodeProject(
            title = cleanTitle,
            primaryLanguage = language,
            description = description.ifBlank { "Generated ${language.displayName} workspace in SWIFT Coding Studio" },
            files = files,
            revisions = listOf(rev),
            linkedThreadId = linkedThreadId
        )
    }

    fun buildStarterFiles(
        slug: String,
        title: String,
        language: SwiftCodeLanguage,
        description: String
    ): List<SwiftCodeFile> {
        val note = description.ifBlank { "$title workspace" }
        val mainFiles: List<SwiftCodeFile> = when (language) {
            SwiftCodeLanguage.PYTHON -> listOf(
                SwiftCodeFile(
                    "src/main.py",
                    language.id,
                    "\"\"\"$title — $note\"\"\"\n\nfrom dataclasses import dataclass\nfrom pathlib import Path\n\n@dataclass(frozen=True)\nclass AppConfig:\n    name: str = \"$title\"\n    output_dir: Path = Path(\"output\")\n\ndef run(config: AppConfig) -> str:\n    return f\"[{config.name}] Ready.\"\n\nif __name__ == \"__main__\":\n    print(run(AppConfig()))\n"
                ),
                SwiftCodeFile(
                    "tests/test_main.py",
                    language.id,
                    "from src.main import AppConfig, run\n\ndef test_run_returns_ready():\n    assert \"Ready\" in run(AppConfig())\n"
                ),
                SwiftCodeFile("requirements.txt", "text", "# Runtime dependencies\n")
            )
            SwiftCodeLanguage.HTML -> listOf(
                SwiftCodeFile(
                    "index.html",
                    "html",
                    "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n  <meta charset=\"UTF-8\">\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n  <title>$title</title>\n  <link rel=\"stylesheet\" href=\"styles.css\">\n</head>\n<body>\n  <main class=\"card\">\n    <span class=\"badge\">SWIFT Coding Studio</span>\n    <h1>$title</h1>\n    <p>$note</p>\n    <button id=\"actionBtn\">Run Demo Action</button>\n    <pre id=\"output\">Ready.</pre>\n  </main>\n  <script src=\"app.js\"></script>\n</body>\n</html>\n"
                ),
                SwiftCodeFile(
                    "styles.css",
                    "css",
                    ":root { color-scheme: dark; font-family: system-ui, sans-serif; }\nbody { margin: 0; min-height: 100vh; display: grid; place-items: center; background: #0C0D0F; color: #F8FAFC; }\n.card { max-width: 520px; width: 90%; padding: 28px; border-radius: 20px; background: #16171B; border: 1px solid #2A2C34; }\n.badge { display: inline-block; padding: 4px 10px; border-radius: 999px; background: rgba(56,189,248,0.16); color: #38BDF8; font-size: 12px; font-weight: 700; }\nbutton { background: #38BDF8; color: #09131D; border: none; padding: 12px 18px; border-radius: 12px; font-weight: 700; cursor: pointer; }\npre { background: #0C0D0F; padding: 12px; border-radius: 12px; overflow-x: auto; }\n"
                ),
                SwiftCodeFile(
                    "app.js",
                    "javascript",
                    "const btn = document.getElementById('actionBtn');\nconst out = document.getElementById('output');\nlet count = 0;\nif (btn && out) {\n  btn.addEventListener('click', () => {\n    count += 1;\n    out.textContent = 'Executed action #' + count + ' at ' + new Date().toLocaleTimeString();\n  });\n}\n"
                )
            )
            SwiftCodeLanguage.JAVASCRIPT -> listOf(
                SwiftCodeFile(
                    "index.js",
                    "javascript",
                    "// $title — $note\nexport function solve(items) {\n  return items.filter(Boolean).map((x, idx) => ({ idx, value: x }));\n}\nconsole.log(solve(['SWIFT', 'Coding', 'Studio']));\n"
                )
            )
            SwiftCodeLanguage.CSS -> listOf(
                SwiftCodeFile(
                    "theme.css",
                    "css",
                    "/* $title */\n.swift-card {\n  background: #16171B;\n  border: 1px solid rgba(56, 189, 248, 0.35);\n  border-radius: 18px;\n  padding: 20px;\n  color: #F8FAFC;\n  transition: transform 180ms ease;\n}\n.swift-card:hover { transform: translateY(-2px); }\n"
                )
            )
            SwiftCodeLanguage.TYPESCRIPT -> listOf(
                SwiftCodeFile(
                    "src/index.ts",
                    "typescript",
                    "export interface TaskResult<T> {\n  ok: boolean;\n  data: T;\n}\n\nexport function runTask(name: string): TaskResult<string> {\n  return { ok: true, data: `${'$'}{name} initialized` };\n}\nconsole.log(runTask(\"$title\"));\n"
                ),
                SwiftCodeFile(
                    "tsconfig.json",
                    "json",
                    "{\n  \"compilerOptions\": {\n    \"target\": \"ES2022\",\n    \"module\": \"ESNext\",\n    \"strict\": true\n  }\n}\n"
                )
            )
            SwiftCodeLanguage.KOTLIN -> listOf(
                SwiftCodeFile(
                    "src/main/kotlin/Main.kt",
                    "kotlin",
                    "package $slug\n\ndata class WorkspaceSummary(val title: String, val ready: Boolean = true)\n\nfun main() {\n    val summary = WorkspaceSummary(\"$title\")\n    println(summary)\n}\n"
                )
            )
            SwiftCodeLanguage.JAVA -> listOf(
                SwiftCodeFile(
                    "src/Main.java",
                    "java",
                    "public final class Main {\n    public static void main(String[] args) {\n        System.out.println(\"$title ready.\");\n    }\n}\n"
                )
            )
            SwiftCodeLanguage.SQL -> listOf(
                SwiftCodeFile(
                    "schema.sql",
                    "sql",
                    "CREATE TABLE IF NOT EXISTS projects (\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\n  name TEXT NOT NULL,\n  language TEXT NOT NULL\n);\nINSERT INTO projects (name, language) VALUES ('$title', 'SQL');\nSELECT id, name, language FROM projects ORDER BY id DESC;\n"
                )
            )
            SwiftCodeLanguage.CSHARP -> listOf(
                SwiftCodeFile(
                    "Program.cs",
                    "csharp",
                    "using System;\n\nnamespace SwiftWorkspace {\n    internal static class Program {\n        private static void Main() => Console.WriteLine(\"$title initialized.\");\n    }\n}\n"
                )
            )
            SwiftCodeLanguage.GO -> listOf(
                SwiftCodeFile(
                    "main.go",
                    "go",
                    "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"$title ready\")\n}\n"
                ),
                SwiftCodeFile("go.mod", "text", "module $slug\n\ngo 1.22\n")
            )
            SwiftCodeLanguage.RUST -> listOf(
                SwiftCodeFile(
                    "src/main.rs",
                    "rust",
                    "fn main() {\n    println!(\"$title initialized.\");\n}\n"
                ),
                SwiftCodeFile("Cargo.toml", "toml", "[package]\nname = \"$slug\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            )
            SwiftCodeLanguage.C -> listOf(
                SwiftCodeFile(
                    "src/main.c",
                    "c",
                    "#include <stdio.h>\n\nint main(void) {\n    printf(\"$title ready\\n\");\n    return 0;\n}\n"
                )
            )
            SwiftCodeLanguage.CPP -> listOf(
                SwiftCodeFile(
                    "src/main.cpp",
                    "cpp",
                    "#include <iostream>\n\nint main() {\n    std::cout << \"$title ready\" << std::endl;\n    return 0;\n}\n"
                )
            )
            SwiftCodeLanguage.PHP -> listOf(
                SwiftCodeFile(
                    "index.php",
                    "php",
                    "<?php\ndeclare(strict_types=1);\necho \"$title ready\\n\";\n"
                )
            )
            SwiftCodeLanguage.BASH -> listOf(
                SwiftCodeFile(
                    "run.sh",
                    "bash",
                    "#!/usr/bin/env bash\nset -euo pipefail\necho \"$title ready\"\n"
                )
            )
            SwiftCodeLanguage.POWERSHELL -> listOf(
                SwiftCodeFile(
                    "Run-SwiftTask.ps1",
                    "powershell",
                    "param([switch]${'$'}DryRun)\nWrite-Output \"$title ready (DryRun=${'$'}DryRun)\"\n"
                )
            )
            SwiftCodeLanguage.DART -> listOf(
                SwiftCodeFile(
                    "lib/main.dart",
                    "dart",
                    "void main() {\n  print('$title ready');\n}\n"
                )
            )
            SwiftCodeLanguage.RUBY -> listOf(
                SwiftCodeFile(
                    "main.rb",
                    "ruby",
                    "# frozen_string_literal: true\nputs \"$title ready\"\n"
                )
            )
            SwiftCodeLanguage.SWIFT_LANG -> listOf(
                SwiftCodeFile(
                    "Sources/main.swift",
                    "swift",
                    "print(\"$title ready\")\n"
                )
            )
        }

        val readme = SwiftCodeFile(
            path = "README.md",
            languageId = "markdown",
            content = "# $title\n\nLanguage: **${language.displayName}**\n\n$note\n\nExported from SWIFT 3.0 Coding Studio.\n"
        )
        return mainFiles + readme
    }

    fun updateFileAndRecordRevision(
        project: SwiftCodeProject,
        filePath: String,
        newContent: String,
        revisionLabel: String? = null
    ): SwiftCodeProject {
        val oldFile = project.files.firstOrNull { it.path == filePath }
        val updatedFiles = if (oldFile != null) {
            project.files.map { if (it.path == filePath) it.copy(content = newContent) else it }
        } else {
            project.files + SwiftCodeFile(filePath, project.primaryLanguage.id, newContent)
        }

        val summary = computeSimpleDiffSummary(oldFile?.content.orEmpty(), newContent, filePath)
        val revNumber = project.revisions.size + 1
        val revision = SwiftCodeRevision(
            label = revisionLabel?.takeIf { it.isNotBlank() } ?: "v$revNumber · Edited $filePath",
            summary = summary,
            files = updatedFiles
        )
        return project.copy(
            files = updatedFiles,
            revisions = (listOf(revision) + project.revisions).take(25),
            updatedAt = System.currentTimeMillis()
        )
    }

    fun computeSimpleDiffSummary(oldText: String, newText: String, filePath: String): String {
        val oldLines = oldText.lines()
        val newLines = newText.lines()
        val added = (newLines - oldLines.toSet()).size
        val removed = (oldLines - newLines.toSet()).size
        return "$filePath: +$added / -$removed lines"
    }

    /**
     * Packages all project files into a genuine ZIP archive inside app filesDir for export/sharing/PC transfer.
     */
    fun exportProjectToZip(context: Context, project: SwiftCodeProject): File {
        val outDir = File(context.filesDir, "swift_exports/code").apply { mkdirs() }
        val safeName = project.title.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "swift_project" }
        val zipFile = File(outDir, "${safeName}_${System.currentTimeMillis() % 100_000}.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            val seenPaths = mutableSetOf<String>()
            project.files.forEach { file ->
                val cleanEntry = file.path.trimStart('/').ifBlank { "file.txt" }
                if (seenPaths.add(cleanEntry)) {
                    zos.putNextEntry(ZipEntry(cleanEntry))
                    zos.write(file.content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
        }
        return zipFile
    }

    /**
     * Assembles an isolated HTML document bundling HTML/CSS/JS files from the workspace
     * so Android WebView (with file access disabled) can render a live preview safely.
     */
    fun buildHtmlSandboxDocument(project: SwiftCodeProject): String {
        val htmlFile = project.files.firstOrNull { it.path.endsWith(".html", ignoreCase = true) }?.content
        val cssContent = project.files.filter { it.path.endsWith(".css", ignoreCase = true) }.joinToString("\n") { it.content }
        val jsContent = project.files.filter { it.path.endsWith(".js", ignoreCase = true) }.joinToString("\n") { it.content }
        if (!htmlFile.isNullOrBlank()) {
            val injectedStyle = if (cssContent.isNotBlank()) "<style>$cssContent</style>" else ""
            val injectedScript = if (jsContent.isNotBlank()) "<script>$jsContent</script>" else ""
            return htmlFile
                .replace("</head>", "$injectedStyle</head>")
                .replace("</body>", "$injectedScript</body>")
        }
        return """
            <!DOCTYPE html>
            <html>
            <head><meta name="viewport" content="width=device-width,initial-scale=1.0"><style>body{background:#0C0D0F;color:#F8FAFC;font-family:monospace;padding:16px;}$cssContent</style></head>
            <body>
            <h3>SWIFT Sandbox Output</h3>
            <pre id="console"></pre>
            <script>
            const _out = document.getElementById('console');
            const _append = (prefix, args) => { _out.textContent += prefix + args.map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' ') + '\n'; };
            console.log = (...a) => _append('', a);
            console.error = (...a) => _append('[ERR] ', a);
            try {
            $jsContent
            } catch (e) { console.error(e.message || e); }
            </script>
            </body></html>
        """.trimIndent()
    }

    /**
     * Executes SQL statements inside an isolated in-memory Android SQLiteDatabase.
     */
    fun runSqlInMemorySandbox(sqlScript: String): String {
        val db = SQLiteDatabase.create(null)
        return try {
            val statements = sqlScript
                .split(';')
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("--") }
            if (statements.isEmpty()) return "No SQL statements found."

            val log = StringBuilder()
            statements.forEachIndexed { index, stmt ->
                val upper = stmt.uppercase()
                if (upper.startsWith("SELECT") || upper.startsWith("PRAGMA") || upper.startsWith("WITH")) {
                    db.rawQuery(stmt, null).use { cursor ->
                        val cols = cursor.columnNames
                        log.appendLine("-- Query ${index + 1} (${cursor.count} rows): ${cols.joinToString(" | ")}")
                        while (cursor.moveToNext()) {
                            val row = (0 until cols.size).joinToString(" | ") { colIdx ->
                                cursor.getString(colIdx) ?: "NULL"
                            }
                            log.appendLine(row)
                        }
                    }
                } else {
                    db.execSQL(stmt)
                    log.appendLine("Executed statement #${index + 1}: OK")
                }
            }
            log.toString().trim().ifBlank { "SQLite sandbox completed with no output." }
        } catch (e: Exception) {
            "SQLite Sandbox Error: ${e.message ?: "Syntax/execution error"}"
        } finally {
            runCatching { db.close() }
        }
    }

    fun serializeFilesJson(files: List<SwiftCodeFile>): String {
        val arr = JSONArray()
        files.forEach { f ->
            arr.put(
                JSONObject().apply {
                    put("path", f.path)
                    put("languageId", f.languageId)
                    put("content", f.content)
                }
            )
        }
        return arr.toString()
    }

    fun parseFilesJson(raw: String): List<SwiftCodeFile> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SwiftCodeFile(
                            path = o.optString("path", "main.txt"),
                            languageId = o.optString("languageId", "text"),
                            content = o.optString("content", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun serializeRevisionsJson(revisions: List<SwiftCodeRevision>): String {
        val arr = JSONArray()
        revisions.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("revisionId", r.revisionId)
                    put("label", r.label)
                    put("timestamp", r.timestamp)
                    put("summary", r.summary)
                }
            )
        }
        return arr.toString()
    }

    fun parseRevisionsJson(raw: String): List<SwiftCodeRevision> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SwiftCodeRevision(
                            revisionId = o.optString("revisionId", UUID.randomUUID().toString()),
                            label = o.optString("label", "Snapshot"),
                            timestamp = o.optLong("timestamp", 0L),
                            summary = o.optString("summary", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
