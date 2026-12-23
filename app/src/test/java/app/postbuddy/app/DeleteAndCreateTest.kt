package app.postbuddy.app

import app.postbuddy.AppContainer
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.db.Platform
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Posts anlegen und löschen mit der echten Datenbank. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PostBuddyApp::class)
class DeleteAndCreateTest {

    @get:Rule
    val work = WorkRule()

    private val container: AppContainer get() = (RuntimeEnvironment.getApplication() as PostBuddyApp).container
    private val dao get() = container.database.postDao()

    private suspend fun main(eventId: Long): List<PostEntity> =
        dao.suggested(eventId, Platform.INSTAGRAM).filter { it.variant == 0 && !it.kept }.sortedBy { it.slot }

    private suspend fun photos(post: PostEntity) = dao.rawPhotos(post.id).sortedBy { it.position }.map { it.photoId }

    private suspend fun removedCount(eventId: Long) =
        container.database.eventDao().observeSummaries().first().single { it.id == eventId }.removedCount

    @Test
    fun `deleting a suggestion keeps the others, also after a rebuild`() = runBlocking {
        val event = TestData.event(container, 60)
        container.postPlanner.planAll()
        val before = main(event)
        assertEquals(3, before.size)
        val expected = listOf(photos(before[0]), photos(before[2]))

        assertTrue(container.eventCoordinator.deletePost(before[1].id, replace = false))
        assertEquals(expected, main(event).map { photos(it) })
        assertEquals(listOf(before[0].id, before[2].id), main(event).map { it.id })
        assertEquals("Nummern rücken auf", listOf(0, 1), main(event).map { it.slot })
        assertEquals(1, removedCount(event))

        assertEquals("nichts neu zu bauen", 0, container.postPlanner.planAll())
        container.database.eventDao().setPlanSignature(event, null)
        container.postPlanner.planAll()
        assertEquals("auch nach dem Neubau", expected, main(event).map { photos(it) })
    }

    @Test
    fun `replacing puts a different post in the same place`() = runBlocking {
        val event = TestData.event(container, 60)
        container.postPlanner.planAll()
        val before = main(event)
        val gone = photos(before[0]).toSet()
        assertTrue(container.eventCoordinator.canReplacePost(before[0].id))
        assertTrue(container.eventCoordinator.deletePost(before[0].id, replace = true))
        val after = main(event)
        assertEquals(3, after.size)
        assertTrue(photos(after[0]).none { it in gone })
        assertEquals(listOf(before[1].id, before[2].id), after.drop(1).map { it.id })
        assertEquals(0, removedCount(event))
    }

    @Test
    fun `nothing is deleted when there is no replacement`() = runBlocking {
        val event = TestData.event(container, 6)
        container.postPlanner.planAll()
        val before = main(event)
        assertEquals(1, before.size)
        assertFalse(container.eventCoordinator.canReplacePost(before[0].id))
        assertFalse(container.eventCoordinator.deletePost(before[0].id, replace = true))
        assertEquals(before.map { it.id }, main(event).map { it.id })
    }

    @Test
    fun `new suggestions come back on request`() = runBlocking {
        val event = TestData.event(container, 60)
        container.postPlanner.planAll()
        while (main(event).isNotEmpty()) container.eventCoordinator.deletePost(main(event).first().id, replace = false)
        assertEquals(3, removedCount(event))
        container.postPlanner.planAll()
        assertTrue(main(event).isEmpty())
        container.eventCoordinator.newSuggestions(event)
        container.postPlanner.planAll()
        assertEquals(3, main(event).size)
        assertEquals(0, removedCount(event))
    }

    @Test
    fun `an own post keeps the order, has no texts and changes nothing else`() = runBlocking {
        val event = TestData.event(container, 60)
        container.postPlanner.planAll()
        val before = main(event).map { it.id to photos(it) }
        val chosen = listOf(9L, 2L, 40L)
        val id = container.postEditor.create(event, chosen)!!
        assertEquals(chosen, photos(dao.get(id)!!))
        assertTrue("keine KI-Texte ohne Auftrag", dao.withoutCaptions().none { it.id == id })
        assertTrue(dao.withoutTikTokTexts().none { it.id == id })
        assertEquals(0, container.postPlanner.planAll())
        assertEquals(before, main(event).map { it.id to photos(it) })

        container.eventCoordinator.rewriteCaptions(id)
        assertTrue("jetzt angefordert", dao.withoutCaptions().any { it.id == id })

        container.eventCoordinator.deletePost(id, replace = false)
        assertNull(dao.get(id))
        assertEquals("zählt nicht als gelöschter Vorschlag", 0, removedCount(event))
        assertEquals(before, main(event).map { it.id to photos(it) })
    }

    @Test
    fun `an own post needs photos`() = runBlocking {
        val event = TestData.event(container, 6)
        assertNull(container.postEditor.create(event, emptyList()))
        assertNull(container.postEditor.create(event + 99, listOf(1L)))
    }

    @Test
    fun `own texts keep the post and free its place without repeating its photos`() = runBlocking {
        val event = TestData.event(container, 60)
        container.postPlanner.planAll()
        val changes = listOf<suspend (Long) -> Unit>(
            { container.postEditor.setCustomCaption(it, "Mein Text") },
            { container.postEditor.setHashtags(it, "sommer") },
            { container.postEditor.setTikTokTexts(it, "Titel", "Beschreibung", "sommer") },
        )
        for (change in changes) {
            val post = main(event).first()
            val kept = photos(post)
            change(post.id)
            assertEquals("Post bleibt", kept, photos(dao.get(post.id)!!))
            val open = dao.suggested(event, Platform.INSTAGRAM).filter { !it.kept }
            assertTrue("keine Fotos doppelt", open.none { p -> photos(p).any { it in kept } })
        }
        // Noch einmal am selben Post ändern baut die übrigen nicht neu.
        val edited = dao.suggested(event, Platform.INSTAGRAM).first { it.edited }
        val before = main(event).map { it.id }
        container.postEditor.setCustomCaption(edited.id, "Noch ein Text")
        assertEquals(before, main(event).map { it.id })
    }

    /** Vergebene Fotos (gepostet, bearbeitet) dürfen in keinem offenen Vorschlag stecken, Hauptvorschläge sich keine teilen. */
    private suspend fun assertNoPhotoTwice(step: String, eventId: Long) {
        val all = dao.observeForEvent(eventId).first()
        val taken = all.filter { it.status == PostStatus.POSTED || (it.kept && !it.own) }
        val open = all.filter { it.status == PostStatus.SUGGESTED && !it.kept }
        val takenPhotos = taken.flatMap { photos(it) }.toSet()
        assertTrue("$step: vergebenes Foto wieder vorgeschlagen", open.none { p -> photos(p).any { it in takenPhotos } })
        val mains = open.filter { it.variant == 0 }.flatMap { photos(it) }
        assertEquals("$step: Foto in zwei Vorschlägen", mains.distinct(), mains)
        assertTrue("$step: keine Vorschläge mehr", mains.isNotEmpty())
    }

    @Test
    fun `no photo is suggested twice after any action`() = runBlocking {
        val event = TestData.event(container, 60)
        val coordinator = container.eventCoordinator
        val editor = container.postEditor
        container.postPlanner.planAll()
        assertNoPhotoTwice("Start", event)

        val posted = main(event).first().id
        coordinator.setPosted(posted, true); assertNoPhotoTwice("gepostet", event)
        coordinator.setPosted(posted, false); assertNoPhotoTwice("zurückgenommen", event)

        val tiktok = main(event).first().id
        coordinator.setTikTokPosted(tiktok, true); assertNoPhotoTwice("TikTok gepostet", event)
        coordinator.setTikTokPosted(tiktok, false); assertNoPhotoTwice("TikTok zurückgenommen", event)

        val edited = main(event).first()
        val before = photos(edited)
        val other = photos(main(event).last()).first()
        editor.swap(edited.id, 1, other)
        editor.finish(edited.id, before.toSet()); assertNoPhotoTwice("Foto getauscht", event)
        assertTrue(other in photos(dao.get(edited.id)!!))
        editor.discard(edited.id); assertNoPhotoTwice("Bearbeitung verworfen", event)

        val own = editor.create(event, photos(main(event).first()).take(3))!!
        coordinator.setPosted(own, true); assertNoPhotoTwice("eigenen Post gepostet", event)
        coordinator.setEventRules(event, 2, 3, 5); assertNoPhotoTwice("eigene Regeln", event)
        assertTrue(main(event).size <= 2)
        coordinator.newSuggestions(event); assertNoPhotoTwice("neue Vorschläge", event)
    }
}
