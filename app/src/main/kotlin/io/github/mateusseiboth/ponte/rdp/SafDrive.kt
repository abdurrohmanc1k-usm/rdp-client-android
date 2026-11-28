package io.github.mateusseiboth.ponte.rdp

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.webkit.MimeTypeMap
import io.github.mateusseiboth.ponte.data.SharedFolder
import android.system.Os
import java.io.FileDescriptor
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Serves the folders the user shared (storage access framework trees) as redirected drives.
 * Windows paths ("\dir\file.txt") are resolved name by name under the tree; a handle keeps the
 * document and, once read or written, an open file descriptor.
 */
class SafDrive(private val resolver: ContentResolver, private val folders: List<SharedFolder>) : DriveCallbacks {
    private class Node(val uri: Uri, val isDirectory: Boolean, val size: Long, val modified: Long)

    private class Handle(val drive: Int, val path: List<String>, var node: Node, val deleteOnClose: Boolean) {
        var descriptor: ParcelFileDescriptor? = null
        var writable = false
    }

    private val trees: List<Uri> = folders.map { Uri.parse(it.uri) }
    private val handles = ConcurrentHashMap<Long, Handle>()
    private val nextHandle = AtomicLong(1)

    /** Drive paths for [RdpNative.addDrive]: one "saf:<index>" per shared folder. */
    fun devices(): List<Pair<String, String>> = folders.mapIndexed { index, folder -> folder.name to "saf:$index" }

    // ---- DriveCallbacks ----

    override fun open(drive: Int, path: String, desiredAccess: Int, disposition: Int, options: Int, attributes: Int): LongArray {
        val tree = trees.getOrNull(drive) ?: return answer(NtStatus.OBJECT_PATH_NOT_FOUND)
        val parts = split(path)
        val existing = runCatching { resolve(tree, parts) }.getOrNull()
        val wantsDirectory = options and CreateRequest.DIRECTORY_FILE != 0
        val wantsFile = options and CreateRequest.NON_DIRECTORY_FILE != 0

        val rule = DISPOSITIONS[disposition] ?: return answer(NtStatus.NOT_SUPPORTED)
        val outcome = if (existing != null) rule.whenExists else rule.whenMissing
        if (outcome == Outcome.FAIL_EXISTS) return answer(NtStatus.OBJECT_NAME_COLLISION)
        if (outcome == Outcome.FAIL_MISSING) return answer(if (parentExists(tree, parts)) NtStatus.OBJECT_NAME_NOT_FOUND else NtStatus.OBJECT_PATH_NOT_FOUND)

        val node = when (outcome) {
            Outcome.CREATE -> create(tree, parts, wantsDirectory) ?: return answer(NtStatus.ACCESS_DENIED)
            else -> existing!!
        }
        if (wantsDirectory && !node.isDirectory) return answer(NtStatus.NOT_A_DIRECTORY)
        if (wantsFile && node.isDirectory) return answer(NtStatus.FILE_IS_A_DIRECTORY)

        val handle = Handle(drive, parts, node, options and CreateRequest.DELETE_ON_CLOSE != 0)
        if (outcome == Outcome.TRUNCATE && !node.isDirectory && !truncateTo(handle, 0)) return answer(NtStatus.ACCESS_DENIED)
        val id = nextHandle.getAndIncrement()
        handles[id] = handle
        return longArrayOf(NtStatus.SUCCESS.toLong(), id, outcome.information.toLong())
    }

    override fun close(handle: Long) {
        val h = handles.remove(handle) ?: return
        closeDescriptor(h)
        if (h.deleteOnClose) runCatching { DocumentsContract.deleteDocument(resolver, h.node.uri) }
    }

    override fun read(handle: Long, offset: Long, length: Int): ByteArray? {
        val h = handles[handle] ?: return null
        return runCatching {
            val fd = descriptorOf(h, write = false)
            val buffer = ByteArray(length)
            var done = 0
            while (done < length) {
                val n = Os.pread(fd, buffer, done, length - done, offset + done)
                if (n <= 0) break
                done += n
            }
            buffer.copyOf(done)
        }.getOrNull()
    }

    override fun write(handle: Long, offset: Long, data: ByteArray): Int {
        val h = handles[handle] ?: return -1
        return runCatching {
            val fd = descriptorOf(h, write = true)
            var done = 0
            while (done < data.size) done += Os.pwrite(fd, data, done, data.size - done, offset + done)
            data.size
        }.getOrDefault(-1)
    }

    override fun stat(handle: Long): LongArray? {
        val h = handles[handle] ?: return null
        val size = h.descriptor?.let { runCatching { Os.fstat(it.fileDescriptor).st_size }.getOrNull() } ?: h.node.size
        return longArrayOf(size, h.node.modified, h.node.modified, if (h.node.isDirectory) 1 else 0)
    }

    override fun list(handle: Long, pattern: String): Array<String>? {
        val h = handles[handle] ?: return null
        if (!h.node.isDirectory) return null
        val glob = split(pattern).lastOrNull() ?: "*"
        val matcher = globRegex(glob)
        val children = runCatching { children(trees[h.drive], h.node.uri) }.getOrDefault(emptyList())
        val dots = if (h.path.isNotEmpty() && glob == "*") listOf(".", "..").map { entry(it, h.node) } else emptyList()
        val entries = children.filter { (name, _) -> matcher.matches(name) }.map { (name, node) -> entry(name, node) }
        return (dots + entries).toTypedArray()
    }

    override fun truncate(handle: Long, size: Long): Int {
        val h = handles[handle] ?: return NtStatus.UNSUCCESSFUL
        return if (truncateTo(h, size)) NtStatus.SUCCESS else NtStatus.ACCESS_DENIED
    }

    override fun remove(handle: Long): Int {
        val h = handles[handle] ?: return NtStatus.UNSUCCESSFUL
        closeDescriptor(h)
        val removed = runCatching { DocumentsContract.deleteDocument(resolver, h.node.uri) }.getOrDefault(false)
        return if (removed) NtStatus.SUCCESS else NtStatus.ACCESS_DENIED
    }

    override fun rename(handle: Long, newPath: String, replace: Boolean): Int {
        val h = handles[handle] ?: return NtStatus.UNSUCCESSFUL
        val tree = trees[h.drive]
        val target = split(newPath)
        val name = target.lastOrNull() ?: return NtStatus.ACCESS_DENIED
        val existing = runCatching { resolve(tree, target) }.getOrNull()
        if (existing != null && !samePath(target, h.path)) {
            if (!replace) return NtStatus.OBJECT_NAME_COLLISION
            runCatching { DocumentsContract.deleteDocument(resolver, existing.uri) }
        }
        closeDescriptor(h)
        return runCatching {
            var uri = h.node.uri
            if (!samePath(target.dropLast(1), h.path.dropLast(1))) {
                val from = resolve(tree, h.path.dropLast(1)) ?: return NtStatus.OBJECT_PATH_NOT_FOUND
                val to = resolve(tree, target.dropLast(1)) ?: return NtStatus.OBJECT_PATH_NOT_FOUND
                uri = DocumentsContract.moveDocument(resolver, uri, from.uri, to.uri) ?: return NtStatus.ACCESS_DENIED
            }
            if (!name.equals(h.path.lastOrNull(), ignoreCase = false)) {
                uri = DocumentsContract.renameDocument(resolver, uri, name) ?: uri
            }
            h.node = Node(uri, h.node.isDirectory, h.node.size, h.node.modified)
            NtStatus.SUCCESS
        }.getOrDefault(NtStatus.ACCESS_DENIED)
    }

    override fun volume(drive: Int): LongArray {
        val tree = trees.getOrNull(drive) ?: return longArrayOf(0, 0)
        val roots = DocumentsContract.buildRootsUri(tree.authority)
        val projection = arrayOf(Root.COLUMN_AVAILABLE_BYTES, Root.COLUMN_CAPACITY_BYTES)
        val sizes = runCatching {
            resolver.query(roots, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val free = cursor.longOr(0, 0)
                val total = cursor.longOr(1, free)
                longArrayOf(maxOf(total, free), free)
            }
        }.getOrNull()
        return sizes ?: longArrayOf(DEFAULT_VOLUME, DEFAULT_VOLUME / 2)
    }

    // ---- documents ----

    private fun split(path: String): List<String> = path.split('\\', '/').filter { it.isNotEmpty() && it != "." }

    private fun samePath(a: List<String>, b: List<String>) =
        a.size == b.size && a.zip(b).all { (x, y) -> x.equals(y, ignoreCase = true) }

    private fun rootNode(tree: Uri): Node {
        val id = DocumentsContract.getTreeDocumentId(tree)
        return Node(DocumentsContract.buildDocumentUriUsingTree(tree, id), true, 0, System.currentTimeMillis())
    }

    /** Walks `parts` from the tree root, matching names without case like Windows does. */
    private fun resolve(tree: Uri, parts: List<String>): Node? {
        var node = rootNode(tree)
        for (part in parts) {
            if (!node.isDirectory) return null
            node = children(tree, node.uri).firstOrNull { (name, _) -> name.equals(part, ignoreCase = true) }?.second ?: return null
        }
        return node
    }

    private fun parentExists(tree: Uri, parts: List<String>): Boolean =
        runCatching { resolve(tree, parts.dropLast(1))?.isDirectory == true }.getOrDefault(false)

    private fun children(tree: Uri, directory: Uri): List<Pair<String, Node>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(directory))
        val result = mutableListOf<Pair<String, Node>>()
        resolver.query(uri, CHILD_COLUMNS, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val isDirectory = cursor.getString(2) == Document.MIME_TYPE_DIR
                val node = Node(DocumentsContract.buildDocumentUriUsingTree(tree, id), isDirectory, cursor.longOr(3, 0), cursor.longOr(4, 0))
                result += name to node
            }
        }
        return result
    }

    private fun create(tree: Uri, parts: List<String>, directory: Boolean): Node? {
        val name = parts.lastOrNull() ?: return null
        val parent = runCatching { resolve(tree, parts.dropLast(1)) }.getOrNull()?.takeIf { it.isDirectory } ?: return null
        val mime = if (directory) Document.MIME_TYPE_DIR else mimeOf(name)
        val uri = runCatching { DocumentsContract.createDocument(resolver, parent.uri, mime, name) }.getOrNull() ?: return null
        return Node(uri, directory, 0, System.currentTimeMillis())
    }

    private fun mimeOf(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    /** The open descriptor, reopened read-write the first time the handle writes. */
    private fun descriptorOf(h: Handle, write: Boolean): FileDescriptor {
        h.descriptor?.takeIf { !write || h.writable }?.let { return it.fileDescriptor }
        closeDescriptor(h)
        val descriptor = resolver.openFileDescriptor(h.node.uri, if (write) "rw" else "r") ?: error("no descriptor")
        h.descriptor = descriptor
        h.writable = write
        return descriptor.fileDescriptor
    }

    private fun truncateTo(h: Handle, size: Long): Boolean = runCatching {
        Os.ftruncate(descriptorOf(h, write = true), size)
        true
    }.getOrDefault(false)

    private fun closeDescriptor(h: Handle) {
        runCatching { h.descriptor?.close() }
        h.descriptor = null
        h.writable = false
    }

    private fun entry(name: String, node: Node): String {
        val kind = if (node.isDirectory) 'd' else 'f'
        return "$kind|${node.size}|${node.modified}|${node.modified}|$name"
    }

    /** Windows wildcards: '*' any run, '?' any one character, case ignored. */
    private fun globRegex(glob: String): Regex {
        val pattern = glob.map { c ->
            when (c) {
                '*' -> ".*"
                '?' -> "."
                else -> Regex.escape(c.toString())
            }
        }.joinToString("")
        return Regex(pattern, RegexOption.IGNORE_CASE)
    }

    private fun answer(status: Int) = longArrayOf(status.toLong(), 0, 0)

    private fun Cursor.longOr(index: Int, fallback: Long) = if (isNull(index)) fallback else getLong(index)

    private enum class Outcome(val information: Int) {
        OPEN(CreateRequest.OPENED),
        CREATE(CreateRequest.CREATED),
        TRUNCATE(CreateRequest.OVERWRITTEN),
        FAIL_EXISTS(0),
        FAIL_MISSING(0),
    }

    private data class Disposition(val whenExists: Outcome, val whenMissing: Outcome)

    private companion object {
        val CHILD_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )

        const val DEFAULT_VOLUME = 64L shl 30

        /** MS-SMB2 2.2.13 CreateDisposition, as what to do when the file exists or not. */
        val DISPOSITIONS = mapOf(
            CreateRequest.SUPERSEDE to Disposition(Outcome.TRUNCATE, Outcome.CREATE),
            CreateRequest.OPEN to Disposition(Outcome.OPEN, Outcome.FAIL_MISSING),
            CreateRequest.CREATE to Disposition(Outcome.FAIL_EXISTS, Outcome.CREATE),
            CreateRequest.OPEN_IF to Disposition(Outcome.OPEN, Outcome.CREATE),
            CreateRequest.OVERWRITE to Disposition(Outcome.TRUNCATE, Outcome.FAIL_MISSING),
            CreateRequest.OVERWRITE_IF to Disposition(Outcome.TRUNCATE, Outcome.CREATE),
        )
    }
}
