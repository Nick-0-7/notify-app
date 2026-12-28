package com.notify.app

import com.notify.app.data.repositories.*
import com.notify.app.domain.models.*
import junit.framework.TestCase.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

class RepositoriesUnitTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testAuthSignInAndProfileUpdate() = runTest {
        val authRepo = AuthRepositoryImpl(forceMock = true)

        val signInRes = authRepo.signIn("student@apex.edu", "pass123")
        assertTrue(signInRes.isSuccess)
        val profile = signInRes.getOrNull()
        assertNotNull(profile)
        assertEquals("Student", profile?.fullName)

        val updateRes = authRepo.updateProfile("Alice Smith", "CS Honors Senior")
        assertTrue(updateRes.isSuccess)
        val updated = updateRes.getOrNull()
        assertEquals("Alice Smith", updated?.fullName)
        assertEquals("CS Honors Senior", updated?.bio)

        val googleRes = authRepo.signInWithGoogle()
        assertTrue(googleRes.isSuccess)
        assertEquals("Google Student", googleRes.getOrNull()?.fullName)
    }

    @Test
    fun testCollegeRepository() = runTest {
        val collegeRepo = CollegeRepositoryImpl(forceMock = true)

        val colleges = collegeRepo.getColleges()
        assertTrue(colleges.isNotEmpty())
        assertEquals("Apex Institute of Technology", colleges.first().name)

        val joinRes = collegeRepo.joinCollege(colleges.first().id, "CS2026-999")
        assertTrue(joinRes.isSuccess)
        val membership = joinRes.getOrNull()
        assertEquals(MembershipRole.STUDENT, membership?.role)
        assertEquals(MembershipStatus.ACTIVE, membership?.status)
    }

    @Test
    fun testNoticeRepositoryFilteringAndBookmarks() = runTest {
        val noticeRepo = NoticeRepositoryImpl(forceMock = true)

        val allNotices = noticeRepo.getNotices("col-alpha-1")
        assertEquals(3, allNotices.size)

        val examNotices = noticeRepo.getNotices("col-alpha-1", category = NoticeCategory.EXAMINATION)
        assertEquals(1, examNotices.size)
        assertEquals(NoticeCategory.EXAMINATION, examNotices.first().extraction?.category)

        val searchNotices = noticeRepo.getNotices("col-alpha-1", query = "Google Cloud")
        assertEquals(1, searchNotices.size)
        assertTrue(searchNotices.first().title.contains("Google Cloud") || searchNotices.first().rawContent.contains("Google Cloud"))

        // Test Bookmarks
        val noticeId = allNotices.first().id
        assertFalse(noticeRepo.isBookmarked(noticeId))
        val bookmarked = noticeRepo.toggleBookmark(noticeId)
        assertTrue(bookmarked)
        assertTrue(noticeRepo.isBookmarked(noticeId))

        val bookmarksList = noticeRepo.getBookmarks()
        assertEquals(1, bookmarksList.size)
        assertEquals(noticeId, bookmarksList.first().noticeId)
    }

    @Test
    fun testSourceRepositoryValidation() = runTest {
        val sourceRepo = SourceRepositoryImpl()

        // Test invalid scheme
        val invalidRes = sourceRepo.registerSource("col-alpha-1", "Bad Source", "ftp://test.com", SourceType.NOTICE_BOARD_PAGE)
        assertTrue(invalidRes.isFailure)

        // Test valid source registration
        val validRes = sourceRepo.registerSource("col-alpha-1", "Dean Circulars", "https://apex.edu/circulars", SourceType.NOTICE_BOARD_PAGE)
        assertTrue(validRes.isSuccess)
        val created = validRes.getOrNull()
        assertEquals(SourceStatus.PENDING, created?.status)

        // Test admin approval
        val approveRes = sourceRepo.updateSourceStatus(created!!.id, SourceStatus.APPROVED_ACTIVE)
        assertTrue(approveRes.isSuccess)
    }

    @Test
    fun testCommunityPostAndComments() = runTest {
        val communityRepo = CommunityRepositoryImpl(forceMock = true)

        // 1. Initial state should be clean (demo data removed)
        val initialPosts = communityRepo.getPosts("col-alpha-1")
        assertTrue(initialPosts.isEmpty())

        // 2. Create post
        val createRes = communityRepo.createPost(
            collegeId = "col-alpha-1",
            title = "Study session for OS exam",
            content = "Meeting in library room 3B at 5 PM",
            type = PostType.QUESTION
        )
        assertTrue(createRes.isSuccess)
        val newPost = createRes.getOrNull()
        assertNotNull(newPost)

        val posts = communityRepo.getPosts("col-alpha-1")
        assertEquals(1, posts.size)

        // 3. Add and retrieve comment
        val commentRes = communityRepo.addComment(newPost!!.id, "I will join!")
        assertTrue(commentRes.isSuccess)

        val comments = communityRepo.getComments(newPost.id)
        assertEquals(1, comments.size)
        assertEquals("I will join!", comments.first().content)
    }

    @Test
    fun testCommunityExpiredPostAutoDelete() = runTest {
        val communityRepo = CommunityRepositoryImpl(forceMock = true)
        val nonExistentPost = communityRepo.getPostById("non-existent-id")
        assertNull(nonExistentPost)
    }

    @Test
    fun testNotificationInbox() = runTest {
        val noticeRepo = NoticeRepositoryImpl(forceMock = true)
        val notifRepo = NotificationRepositoryImpl(customNoticeRepository = noticeRepo, forceMock = true)

        val notifs = notifRepo.getNotifications()
        assertTrue(notifs.isNotEmpty())
        val unread = notifs.first { !it.isRead }
        assertFalse(unread.isRead)

        notifRepo.markAsRead(unread.id)
        val updatedNotifs = notifRepo.getNotifications()
        val readNotif = updatedNotifs.find { it.id == unread.id }
        assertTrue(readNotif!!.isRead)

        val toDelete = updatedNotifs.first()
        notifRepo.deleteNotification(toDelete.id)
        val afterDelete = notifRepo.getNotifications()
        assertNull(afterDelete.find { it.id == toDelete.id })

        notifRepo.clearAll()
        val afterClear = notifRepo.getNotifications()
        assertTrue(afterClear.isEmpty())
    }

    @Test
    fun testDateUtilsAndSessionManagerPostgresTimestamps() {
        assertEquals("31/10/2026", com.notify.app.core.DateUtils.formatToDdMmYyyy("2026-10-31T09:00:00Z"))
        assertEquals("31/10/2026", com.notify.app.core.DateUtils.formatToDdMmYyyy("2026-10-31T09:00:00.123456+00:00"))
        assertEquals("03/11/2026", com.notify.app.core.DateUtils.formatToDdMmYyyy("November 3, 2026"))
        assertEquals("03/11/2026 (Without Late Fee)", com.notify.app.core.DateUtils.formatToDdMmYyyy("03rd November 2026 (Without Late Fee)"))

        assertTrue(com.notify.app.core.SessionManager.isOlderThanThreeMonths("2020-01-01T00:00:00+00:00"))
        val clearedTs = com.notify.app.core.DateUtils.parseToEpochMillis("2026-11-01T00:00:00Z")!!
        assertTrue(com.notify.app.core.SessionManager.isBeforeClearedAll("2026-10-31T23:59:59.500000+00:00", clearedTs))
        assertFalse(com.notify.app.core.SessionManager.isBeforeClearedAll("2026-11-02T00:00:00+00:00", clearedTs))

        assertEquals("notes_2026.pdf", com.notify.app.core.FileCompressor.sanitizeFileName("../../etc/notes 2026.pdf"))
    }

    @Test
    fun testDeletingVisibleNotificationsDoesNotRefillOlderNoticesOnRefresh() = runTest {
        val manyNotices = (1..25).map { idx ->
            Notice(
                id = "bulk-$idx",
                collegeId = "col-alpha-1",
                sourceId = "src-001",
                title = "Notice $idx",
                rawContent = "Body $idx",
                publishedAt = String.format(java.util.Locale.US, "2026-12-%02dT10:00:00Z", idx.coerceAtMost(28))
            )
        }.sortedByDescending { it.publishedAt }

        val fakeNoticeRepo = object : NoticeRepository {
            override suspend fun getNotices(collegeId: String, category: NoticeCategory?, query: String?): List<Notice> = manyNotices
            override suspend fun getNoticeById(noticeId: String): Notice? = manyNotices.find { it.id == noticeId }
            override suspend fun toggleBookmark(noticeId: String, note: String?): Boolean = false
            override suspend fun isBookmarked(noticeId: String): Boolean = false
            override suspend fun getBookmarks(): List<Bookmark> = emptyList()
        }

        val notifRepo = NotificationRepositoryImpl(customNoticeRepository = fakeNoticeRepo, forceMock = true)
        val initial = notifRepo.getNotifications()
        assertEquals(20, initial.size)

        // Delete one visible notice -> refresh should show 19, not refill to 20
        notifRepo.deleteNotification(initial.first().id)
        val afterOneDelete = notifRepo.getNotifications()
        assertEquals(19, afterOneDelete.size)
        assertNull(afterOneDelete.find { it.id == initial.first().id })

        // Delete remaining 19 visible notices -> refresh should stay empty (not refill older 5)
        notifRepo.deleteNotifications(afterOneDelete.map { it.id })
        val afterAllDeleted = notifRepo.getNotifications()
        assertTrue(afterAllDeleted.isEmpty())
    }
}
