package com.clgmate.app;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Pure JVM unit tests for CLG MATE v2.5.0 Firebase sync helpers, deterministic IDs,
 * and schema constants. Run with `./gradlew testDebugUnitTest`.
 */
public class SyncAndMigrationUnitTest {

    @Test
    public void firebaseConfigMatchesProvisionedProject() {
        assertEquals("boreal-antonym-5xtlg", FirebaseConfig.PROJECT_ID);
        assertEquals("ai-studio-clgmate-9c288ad5-3693-49aa-abb7-1fbac9778350", FirebaseConfig.FIRESTORE_DATABASE_ID);
        assertTrue(FirebaseConfig.WEB_CLIENT_ID.endsWith(".apps.googleusercontent.com"));
        assertTrue(FirebaseConfig.CLOUD_SCHEMA_VERSION >= 2);
    }

    @Test
    public void subjectSlugMatchesFirestoreIdPattern() {
        String slug = FirestoreSyncManager.slugify("Pharmaceutics I (BP103T) - Lab!");
        assertTrue(slug.startsWith("subj_"));
        assertTrue(slug.matches("^[a-zA-Z0-9_\\-]+$"));
        assertTrue(slug.length() <= 128);
    }

    @Test
    public void emptySubjectSlugStillValidFirestoreId() {
        String slug = FirestoreSyncManager.slugify("   ");
        assertEquals("subj_subject", slug);
        assertTrue(slug.matches("^[a-zA-Z0-9_\\-]+$"));
    }

    @Test
    public void attendanceConstantsRemainBackwardCompatible() {
        assertEquals(1, AppDb.ATTENDED);
        assertEquals(2, AppDb.MISSED);
        assertEquals(3, AppDb.OFF);
    }
}
