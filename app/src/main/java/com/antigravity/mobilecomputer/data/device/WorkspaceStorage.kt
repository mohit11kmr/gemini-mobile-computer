package com.antigravity.mobilecomputer.data.device

import java.io.File

data class WorkspaceFileInfo(
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

class WorkspaceStorage(private val workspaceDir: File) {

    init {
        if (!workspaceDir.exists()) {
            workspaceDir.mkdirs()
        }
    }

    fun resolveSafeFile(filename: String): File {
        val trimmed = filename.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Filename cannot be blank")
        }
        if (trimmed.contains('\u0000')) {
            throw SecurityException("Filename contains null byte")
        }
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") || trimmed == ".") {
            throw SecurityException("Invalid workspace filename: $filename")
        }
        val baseCanonical = workspaceDir.canonicalFile
        val target = File(baseCanonical, trimmed)
        val targetCanonical = target.canonicalFile
        if (targetCanonical.parentFile != baseCanonical) {
            throw SecurityException("Path escapes workspace sandbox: $filename")
        }
        return targetCanonical
    }

    fun listFiles(): List<WorkspaceFileInfo> {
        if (!workspaceDir.exists()) return emptyList()
        return workspaceDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.map {
                WorkspaceFileInfo(
                    name = it.name,
                    sizeBytes = it.length(),
                    lastModifiedMs = it.lastModified()
                )
            }
            ?: emptyList()
    }

    fun exists(filename: String): Boolean {
        return try {
            resolveSafeFile(filename).exists()
        } catch (_: Exception) {
            false
        }
    }

    fun readText(filename: String, maxChars: Int = 32000): String {
        val file = resolveSafeFile(filename)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("File does not exist: $filename")
        }
        val content = file.readText(Charsets.UTF_8)
        return if (content.length > maxChars) {
            content.substring(0, maxChars) + "\n... [truncated, total ${content.length} chars]"
        } else {
            content
        }
    }

    fun writeText(filename: String, content: String): WorkspaceFileInfo {
        if (!workspaceDir.exists()) {
            workspaceDir.mkdirs()
        }
        val file = resolveSafeFile(filename)
        file.writeText(content, Charsets.UTF_8)
        return WorkspaceFileInfo(
            name = file.name,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified()
        )
    }

    fun writeBytes(filename: String, bytes: ByteArray): WorkspaceFileInfo {
        if (!workspaceDir.exists()) {
            workspaceDir.mkdirs()
        }
        val file = resolveSafeFile(filename)
        file.writeBytes(bytes)
        return WorkspaceFileInfo(
            name = file.name,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified()
        )
    }

    fun deleteFile(filename: String): Boolean {
        val file = resolveSafeFile(filename)
        return file.exists() && file.delete()
    }
}
