package com.example.data.remote.cloud

import android.content.Context
import com.example.R
import com.example.data.model.CollectionFolder
import com.example.data.model.StarredRepo
import com.example.data.model.VaultPreferences
import com.google.firebase.FirebaseApp
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        fun createOrNull(context: Context): CloudSyncRepository? = runCatching {
            val appCtx = context.applicationContext
            if (FirebaseApp.getApps(appCtx).isEmpty()) {
                FirebaseApp.initializeApp(appCtx)
            }
            val databaseId = appCtx.getString(R.string.firestore_database_id)
            CloudSyncRepository(
                db = FirebaseFirestore.getInstance(databaseId),
                auth = Firebase.auth
            )
        }.getOrNull()
    }

    private sealed interface PendingColOp {
        data class Active(val folder: CollectionFolder) : PendingColOp
        data class Tombstone(val id: String, val deletedAtMillis: Long) : PendingColOp
    }

    fun authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        auth.addAuthStateListener(listener)
        trySend(auth.currentUser)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    fun currentUserIdentity(): CloudUserIdentity? {
        val user = auth.currentUser ?: return null
        val uid = user.uid.takeIf { it.isNotBlank() } ?: return null
        return CloudUserIdentity(
            uid = uid,
            displayName = user.displayName,
            email = user.email
        )
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing cloud sync.")
    }

    private fun preferencesDocRef(uid: String) =
        db.collection("users").document(uid).collection("private").document("preferences")

    private fun collectionsColRef(uid: String) =
        db.collection("users").document(uid).collection("collections")

    private fun repoMetaColRef(uid: String) =
        db.collection("users").document(uid).collection("repoMeta")

    fun observePreferences(userId: String): Flow<CloudPreferencesDoc?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user listener." }
        val docRef = preferencesDocRef(uid)
        val path = docRef.path
        docRef.snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(
                    CloudPreferencesDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.GET, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeCollections(userId: String): Flow<List<CloudCollectionDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user listener." }
        val colRef = collectionsColRef(uid)
        val path = colRef.path
        colRef.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    CloudCollectionDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeRepoMeta(userId: String): Flow<List<CloudRepoMetaDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user listener." }
        val colRef = repoMetaColRef(uid)
        val path = colRef.path
        colRef.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    CloudRepoMetaDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    suspend fun fetchCloudBundle(userId: String): Result<CloudBundle> {
        var currentPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user fetch." }

            val prefsRef = preferencesDocRef(uid)
            currentPath = prefsRef.path
            val prefsSnap = prefsRef.get().await()
            val prefsDoc = if (prefsSnap.exists()) {
                prefsSnap.toObject(
                    CloudPreferencesDoc::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else {
                null
            }

            val colsRef = collectionsColRef(uid)
            currentPath = colsRef.path
            val colsSnap = colsRef.get().await()
            val colDocs = colsSnap.toObjects(
                CloudCollectionDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )

            val metaRef = repoMetaColRef(uid)
            currentPath = metaRef.path
            val metaSnap = metaRef.get().await()
            val metaDocs = metaSnap.toObjects(
                CloudRepoMetaDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )

            Result.success(
                CloudBundle(
                    preferences = prefsDoc,
                    collections = colDocs,
                    repoMeta = metaDocs
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, currentPath)
            Result.failure(e)
        }
    }

    suspend fun upsertPreferences(
        userId: String,
        prefs: VaultPreferences,
        knownRemoteExists: Boolean? = null
    ): Result<Unit> {
        var docPath = "users/$userId/private/preferences"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val docRef = preferencesDocRef(uid)
            docPath = docRef.path
            val exists = knownRemoteExists ?: docRef.get().await().exists()
            if (exists) {
                docRef.update(CloudPayloadMapper.preferencesUpdateMap(prefs)).await()
            } else {
                docRef.set(CloudPayloadMapper.preferencesCreateMap(uid, prefs)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertCollection(
        userId: String,
        folder: CollectionFolder,
        deleted: Boolean = false,
        deletedAtMillis: Long = folder.updatedAtMillis,
        knownRemoteExists: Boolean? = null
    ): Result<Unit> {
        var docPath = "users/$userId/collections/${folder.id}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(CloudPayloadMapper.isValidFirestoreId(folder.id)) {
                "Invalid collection folder ID: ${folder.id}"
            }
            val docRef = collectionsColRef(uid).document(folder.id)
            docPath = docRef.path
            val exists = knownRemoteExists ?: docRef.get().await().exists()
            val clientTs = if (deleted) deletedAtMillis else folder.updatedAtMillis
            if (exists) {
                docRef.update(
                    CloudPayloadMapper.collectionUpdateMap(
                        name = folder.name,
                        iconName = folder.iconName,
                        deleted = deleted,
                        updatedAtMillis = clientTs
                    )
                ).await()
            } else {
                docRef.set(
                    CloudPayloadMapper.collectionCreateMap(
                        uid = uid,
                        name = folder.name,
                        iconName = folder.iconName,
                        deleted = deleted,
                        updatedAtMillis = clientTs
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertRepoMeta(
        userId: String,
        repo: StarredRepo,
        knownRemoteExists: Boolean? = null
    ): Result<Unit> {
        val docId = repo.id.toString()
        var docPath = "users/$userId/repoMeta/$docId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(CloudPayloadMapper.isValidFirestoreId(docId)) { "Invalid repo ID: $docId" }
            val docRef = repoMetaColRef(uid).document(docId)
            docPath = docRef.path
            val exists = knownRemoteExists ?: docRef.get().await().exists()
            if (exists) {
                docRef.update(CloudPayloadMapper.repoMetaUpdateMap(repo)).await()
            } else {
                docRef.set(CloudPayloadMapper.repoMetaCreateMap(uid, repo)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun pushCollectionsBatch(
        userId: String,
        activeFolders: List<CollectionFolder>,
        deletedTombstones: Map<String, Long>,
        existingRemoteColIds: Set<String>
    ): Result<Unit> {
        val basePath = "users/$userId/collections"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user batch write." }

            val ops = buildList {
                activeFolders.forEach { folder ->
                    if (CloudPayloadMapper.isValidFirestoreId(folder.id)) {
                        add(PendingColOp.Active(folder))
                    }
                }
                deletedTombstones.forEach { (id, ts) ->
                    if (CloudPayloadMapper.isValidFirestoreId(id)) {
                        add(PendingColOp.Tombstone(id, ts))
                    }
                }
            }

            ops.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { op ->
                    when (op) {
                        is PendingColOp.Active -> {
                            val docRef = collectionsColRef(uid).document(op.folder.id)
                            if (op.folder.id in existingRemoteColIds) {
                                batch.update(
                                    docRef,
                                    CloudPayloadMapper.collectionUpdateMap(
                                        name = op.folder.name,
                                        iconName = op.folder.iconName,
                                        deleted = false,
                                        updatedAtMillis = op.folder.updatedAtMillis
                                    )
                                )
                            } else {
                                batch.set(
                                    docRef,
                                    CloudPayloadMapper.collectionCreateMap(
                                        uid = uid,
                                        name = op.folder.name,
                                        iconName = op.folder.iconName,
                                        deleted = false,
                                        updatedAtMillis = op.folder.updatedAtMillis
                                    )
                                )
                            }
                        }

                        is PendingColOp.Tombstone -> {
                            val docRef = collectionsColRef(uid).document(op.id)
                            if (op.id in existingRemoteColIds) {
                                batch.update(
                                    docRef,
                                    CloudPayloadMapper.collectionUpdateMap(
                                        name = "Deleted Folder",
                                        iconName = "folder",
                                        deleted = true,
                                        updatedAtMillis = op.deletedAtMillis
                                    )
                                )
                            } else {
                                batch.set(
                                    docRef,
                                    CloudPayloadMapper.collectionCreateMap(
                                        uid = uid,
                                        name = "Deleted Folder",
                                        iconName = "folder",
                                        deleted = true,
                                        updatedAtMillis = op.deletedAtMillis
                                    )
                                )
                            }
                        }
                    }
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, basePath)
            Result.failure(e)
        }
    }

    suspend fun pushRepoMetaBatch(
        userId: String,
        repos: List<StarredRepo>,
        existingRemoteRepoIds: Set<String>
    ): Result<Unit> {
        val basePath = "users/$userId/repoMeta"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user batch write." }

            repos.filter { CloudPayloadMapper.isValidFirestoreId(it.id.toString()) }
                .chunked(400)
                .forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { repo ->
                        val docId = repo.id.toString()
                        val docRef = repoMetaColRef(uid).document(docId)
                        if (docId in existingRemoteRepoIds) {
                            batch.update(docRef, CloudPayloadMapper.repoMetaUpdateMap(repo))
                        } else {
                            batch.set(docRef, CloudPayloadMapper.repoMetaCreateMap(uid, repo))
                        }
                    }
                    batch.commit().await()
                }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, basePath)
            Result.failure(e)
        }
    }
}
