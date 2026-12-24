package com.z2846852.mysoul

import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalRepositoryBackupTest {
    @get:Rule val folder=TemporaryFolder()

    @Test fun completeCloneAndUpdateWithoutLosingEdits(){
        val source=folder.newFolder("source")
        val parent=folder.newFolder("copies").canonicalFile
        val spec=BackupRepository("Example",source.absolutePath,"main")
        val original=File(source,"sample.txt")
        Git.init().setDirectory(source).setInitialBranch("main").call().use{git->
            original.writeText("first")
            git.add().addFilepattern("sample.txt").call()
            val first=git.commit().setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid").setMessage("first").call()
            git.tag().setName("example").setObjectId(first).setAnnotated(false).call()
            git.branchCreate().setName("archive").setStartPoint(first.name).call()
            original.writeText("second")
            git.add().addFilepattern("sample.txt").call()
            git.commit().setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid").setMessage("second").call()

            assertEquals(LocalRepositoryBackup.Result.CLONED,LocalRepositoryBackup.update(parent,spec,null))
            val copy=File(parent,"Example")
            val text=File(copy,"sample.txt")
            assertEquals("second",text.readText())
            Git.open(copy).use{local->
                assertNotNull(local.repository.resolve("refs/remotes/origin/archive"))
                assertNotNull(local.repository.resolve("refs/tags/example"))
                assertEquals(2,local.log().call().count())
                assertFalse(File(copy,".git/shallow").exists())
            }

            original.writeText("third")
            git.add().addFilepattern("sample.txt").call()
            git.commit().setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid").setMessage("third").call()
            assertEquals(LocalRepositoryBackup.Result.UPDATED,LocalRepositoryBackup.update(parent,spec,null))
            assertEquals("third",text.readText())

            text.writeText("manual local edit")
            assertEquals(LocalRepositoryBackup.Result.LOCAL_CHANGES,LocalRepositoryBackup.update(parent,spec,null))
            assertEquals("manual local edit",text.readText())
            assertEquals(LocalRepositoryBackup.Result.REMOTE_CHANGED,
                LocalRepositoryBackup.update(parent,spec.copy(origin="/not-the-original"),null))
            assertEquals("manual local edit",text.readText())
        }
    }

    @Test fun existingDirectoryIsNotReplaced(){
        val parent=folder.newFolder("copies").canonicalFile
        val copy=File(parent,"Example").apply{mkdirs()}
        val original=File(copy,"keep.txt").apply{writeText("keep")}
        val spec=BackupRepository("Example","/missing","main")
        assertEquals(LocalRepositoryBackup.Result.INVALID_DIRECTORY,LocalRepositoryBackup.update(parent,spec,null))
        assertEquals("keep",original.readText())
    }
}
