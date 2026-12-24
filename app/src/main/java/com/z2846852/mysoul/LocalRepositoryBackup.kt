package com.z2846852.mysoul

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.MergeCommand
import org.eclipse.jgit.transport.CredentialItem
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.TagOpt
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.File
import java.nio.file.Files

/** Independent Git working copies, never an app-cache export or a public-repo submodule. */
internal data class BackupRepository(val name:String,val origin:String,val branch:String) {
    val remoteRef get()="refs/remotes/origin/$branch"
    companion object {
        val known=listOf(
            BackupRepository("MyDiary","https://github.com/z2846852/mydiary.git","master"),
            BackupRepository("MyHealthData","https://github.com/z2846852/MyHealthData.git","main")
        )
    }
}

internal object LocalRepositoryBackup {
    const val FOLDER="MyThink/Repositories"
    enum class Result { CLONED, UPDATED, CURRENT, LOCAL_CHANGES, DIVERGED, REMOTE_CHANGED, BRANCH_CHANGED, INVALID_DIRECTORY }

    /** Limit reuse of the app credential to the exact original HTTPS Git host. */
    fun githubCredentials(secret:String):CredentialsProvider {
        val delegate=UsernamePasswordCredentialsProvider("x-access-token",secret)
        return object:CredentialsProvider(){
            override fun isInteractive()=false
            override fun supports(vararg items:CredentialItem)=delegate.supports(*items)
            override fun get(uri:URIish,vararg items:CredentialItem):Boolean {
                if(uri.scheme!="https"||!uri.host.equals("github.com",ignoreCase=true)||
                    uri.port !in listOf(-1,443)||uri.pass!=null)return false
                return delegate.get(uri,*items)
            }
        }
    }

    // Never replace a caller-owned directory, or follow a substituted link.
    private fun directory(parent:File,spec:BackupRepository):File {
        require(spec.name.matches(Regex("[A-Za-z0-9_-]+")))
        require(parent.canonicalFile==parent.absoluteFile){"Invalid backup root"}
        val file=File(parent,spec.name)
        require(file.canonicalFile==file.absoluteFile){"Invalid backup directory"}
        return file
    }

    fun update(parent:File,spec:BackupRepository,credentials:CredentialsProvider?):Result {
        val target=directory(parent,spec)
        if(target.exists())return refresh(target,spec,credentials)
        check(parent.isDirectory||parent.mkdirs()){"Cannot create backup root"}
        val partial=Files.createTempDirectory(parent.toPath(),".clone-").toFile()
        try{
            // Clone into a separate directory; a failed/cancelled download cannot erase an existing clone.
            val clone=Git.cloneRepository().setURI(spec.origin)
                .setBranch("refs/heads/"+spec.branch).setCloneAllBranches(true)
                .setTagOption(TagOpt.FETCH_TAGS).setDirectory(partial).setTimeout(120)
            if(credentials!=null)clone.setCredentialsProvider(credentials)
            clone.call().use{git->
                val config=git.repository.config
                config.setBoolean("core",null,"filemode",false)
                config.setString("http",null,"followRedirects","false")
                config.save()
                check(git.repository.resolve("HEAD")!=null){"Missing HEAD"}
            }
            check(!target.exists()&&partial.renameTo(target)){"Cannot publish backup directory"}
            return Result.CLONED
        }finally{
            // Only our unique staging directory is removed, never the final directory.
            if(partial.exists())partial.deleteRecursively()
        }
    }

    private fun refresh(target:File,spec:BackupRepository,credentials:CredentialsProvider?):Result {
        val dot=File(target,".git")
        if(!target.isDirectory||!dot.isDirectory||dot.canonicalFile!=dot.absoluteFile)return Result.INVALID_DIRECTORY
        Git.open(target).use{git->
            val repo=git.repository
            if(repo.workTree.canonicalFile!=target.canonicalFile)return Result.INVALID_DIRECTORY
            // Do not pass a GitHub credential to a user-modified origin or follow an external redirect.
            val config=repo.config
            if(!config.getStringList("remote","origin","url").contentEquals(arrayOf(spec.origin)))return Result.REMOTE_CHANGED
            if(repo.fullBranch!="refs/heads/"+spec.branch)return Result.BRANCH_CHANGED
            if(!git.status().call().isClean)return Result.LOCAL_CHANGES
            val before=repo.resolve("HEAD")?:return Result.INVALID_DIRECTORY
            val fetch=git.fetch().setRemote(spec.origin)
                .setRefSpecs(RefSpec("+refs/heads/*:refs/remotes/origin/*"))
                .setTagOpt(TagOpt.FETCH_TAGS).setTimeout(120)
            config.setString("http",null,"followRedirects","false")
            config.save()
            if(credentials!=null)fetch.setCredentialsProvider(credentials)
            fetch.call()
            // No reset, stash, force checkout or automatic upload. FF-only will preserve diverged commits.
            val incoming=repo.resolve(spec.remoteRef)?:return Result.INVALID_DIRECTORY
            if(!git.status().call().isClean)return Result.LOCAL_CHANGES
            val result=git.merge().include(incoming).setFastForward(MergeCommand.FastForwardMode.FF_ONLY).call()
            if(!result.mergeStatus.isSuccessful)return Result.DIVERGED
            return if(repo.resolve("HEAD")==before)Result.CURRENT else Result.UPDATED
        }
    }

    fun isReady(parent:File,spec:BackupRepository):Boolean=runCatching{
        val dir=directory(parent,spec)
        File(dir,".git").isDirectory
    }.getOrDefault(false)
}
