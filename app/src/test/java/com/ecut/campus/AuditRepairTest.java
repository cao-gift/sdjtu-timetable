package com.ecut.campus;

import com.ecut.campus.data.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.*;

public class AuditRepairTest {
    private static JSONObject table() throws Exception {
        return new JSONObject("""
            {"semester":{"id":"S","totalWeeks":24,"startDate":"2026-08-24"},
             "courses":[{"key":"k","name":"测试课","sessions":[
                {"dayOfWeek":1,"startSection":1,"endSection":2,"weeks":[1,2]}]}]}
            """);
    }

    private static JSONObject session(JSONObject root) throws Exception {
        return root.getJSONArray("courses").getJSONObject(0).getJSONArray("sessions").getJSONObject(0);
    }

    private static JSONObject todo() throws Exception {
        return new JSONObject().put("id", "a").put("title", "作业");
    }

    @Test public void boundedStreamAllowsExactLimit() throws Exception {
        assertEquals(8, AppBackup.readLimited(new ByteArrayInputStream(new byte[8]), 8).length);
        assertThrows(IOException.class, () -> AppBackup.readLimited(new ByteArrayInputStream(new byte[9]), 8));
        assertThrows(IOException.class, () -> AppBackup.readLimited(new ByteArrayInputStream(new byte[1]), 0));
    }

    @Test public void zipRequiresCompletePhotoSet() throws Exception {
        JSONObject item = todo().put("photos", new JSONArray().put("a.jpg"));
        JSONObject todos = new JSONObject().put("items", new JSONArray().put(item));
        JSONObject root = AppBackup.build("1.8.1", "", null, null, null, null, todos, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBundleBeforeRestore(
                new AppBackup.Bundle(root, Map.of(), true)));
        assertThrows(JSONException.class, () -> AppBackup.validateBundleBeforeRestore(
                new AppBackup.Bundle(root, Map.of("a.jpg", new byte[1], "other.jpg", new byte[1]), true)));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AppBackup.writeZipBundle(out, root, Map.of("a.jpg", new byte[]{1, 2, 3}));
        AppBackup.Bundle read = AppBackup.readStream(new ByteArrayInputStream(out.toByteArray()));
        AppBackup.validateBundleBeforeRestore(read);
        assertArrayEquals(new byte[]{1, 2, 3}, read.todoPhotos.get("a.jpg"));
    }

    @Test public void migrateLegacyActiveAndRejectConflict() throws Exception {
        JSONObject archive = new JSONObject().put("timetables", new JSONArray().put(table())).put("active", "S");
        AppBackup.validateArchiveObject(archive);
        assertEquals("S", archive.getString("activeSemesterId"));
        assertFalse(archive.has("active"));
        archive.put("active", "other");
        assertThrows(JSONException.class, () -> AppBackup.validateArchiveObject(archive));
    }

    @Test public void legacySingleSemesterWithoutIdBecomesReadable() throws Exception {
        JSONObject tt = table();
        tt.getJSONObject("semester").remove("id");
        JSONObject root = new JSONObject().put("timetables", new JSONArray().put(tt));
        AppBackup.validateArchiveObject(root);
        assertEquals("custom_legacy", root.getString("activeSemesterId"));
        assertEquals(root.getString("activeSemesterId"), Timetable.fromJsonStrict(tt).semester.id);
    }

    @Test public void rejectMalformedFriends() throws Exception {
        JSONObject backup = new JSONObject().put("friends", new JSONArray().put(
                new JSONObject().put("id", "a").put("name", "张三").put("code", "bad")));
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(backup));
    }

    @Test public void missingAndEmptyAbsencesDifferFromMalformed() throws Exception {
        JSONObject fun = new JSONObject();
        JSONObject backup = new JSONObject().put("fun", fun);
        AppBackup.validateBeforeRestore(backup);
        fun.put("absences", new JSONObject());
        AppBackup.validateBeforeRestore(backup);
        fun.put("absences", new JSONArray());
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(backup));
    }

    @Test public void todoIdsUnique() throws Exception {
        JSONArray items = new JSONArray().put(todo()).put(todo().put("title", "另一项"));
        assertThrows(JSONException.class, () -> AppBackup.validateTodos(new JSONObject().put("items", items)));
    }

    @Test public void todoTitleRequiredForEveryRow() throws Exception {
        JSONArray items = new JSONArray().put(todo()).put(new JSONObject().put("id", "b"));
        assertThrows(JSONException.class, () -> AppBackup.validateTodos(new JSONObject().put("items", items)));
    }

    @Test public void corruptSemesterCannotBeRewrittenAsEmpty() throws Exception {
        JSONObject bad = table().put("courses", "bad");
        assertThrows(JSONException.class, () -> Timetable.fromJsonStrict(bad));
        assertEquals("bad", bad.getString("courses"));
    }

    @Test public void rawWeeksNeverTruncateToPartialOrAll() throws Exception {
        for (String raw : new String[]{"1-2,61", "61", "-1", "3-", "4,未知", "0", "1.5", "1,,2"}) {
            JSONObject root = table();
            session(root).remove("weeks");
            session(root).put("weeksRaw", raw);
            assertThrows(raw, JSONException.class, () -> Timetable.fromJsonStrict(root));
            assertThrows(raw, JSONException.class, () -> TimetableStore.importJson(root.toString()));
        }
        assertTrue(WeekRange.validImport("1-4周(单),5-8周(双)"));
    }

    @Test public void invalidSectionCannotMoveToLastPeriod() throws Exception {
        for (Number value : new Number[]{17, 30, 2.5}) {
            JSONObject root = table();
            session(root).put("startSection", value).put("endSection", value);
            assertThrows(JSONException.class, () -> Timetable.fromJsonStrict(root));
            assertThrows(JSONException.class, () -> TimetableStore.importJson(root.toString()));
        }
        Timetable tt = Timetable.fromJsonStrict(table());
        Timetable.Session row = tt.courses.get(0).sessions.get(0);
        row.startSection = row.endSection = 17;
        assertTrue(IcsExporter.collectEvents(tt, ScheduleSettings.createDefault()).isEmpty());
    }

    @Test public void updatedMoveReplacesRoomOnce() throws Exception {
        Timetable a = Timetable.fromJsonStrict(table()), b = Timetable.fromJsonStrict(table());
        for (Timetable tt : new Timetable[]{a, b}) {
            Timetable.Adjust adj = new Timetable.Adjust();
            adj.type = "move";
            adj.courseKey = "k";
            adj.name = "测试课";
            adj.week = adj.day = adj.start = adj.toWeek = adj.toStart = 1;
            adj.end = adj.toDay = adj.toEnd = 2;
            adj.toLocation = tt == a ? "A101" : "B202";
            tt.adjusts.add(adj);
        }
        Timetable merged = TimetableStore.merge(a, b);
        assertEquals(1, merged.adjusts.size());
        assertEquals("B202", merged.adjusts.get(0).toLocation);
    }

    @Test public void examVisibleWithoutActiveTerm() throws Exception {
        JSONObject data = new JSONObject().put("exams", new JSONArray().put(
                new JSONObject().put("name", "考试").put("time", "2026-08-24 09:00-10:30")));
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        cfg.showExams = true;
        for (int state : new int[]{WidgetDay.OK, WidgetDay.NO_TIMETABLE, WidgetDay.AFTER}) {
            WidgetDay.Card card = WidgetDay.buildEnhanced(state, "2026-08-24", 1, "2026-08-24",
                    Collections.emptyList(), Collections.emptyList(), 460, 4, WidgetDay.WIDE,
                    null, "", 0, ExamCountdown.parseAll(data), null, null, cfg);
            assertEquals(1, card.chips.size());
        }
    }

    @Test public void scheduleRequiresUniqueCompleteEnabledSections() throws Exception {
        JSONObject root = ScheduleSettings.createDefault().toJson();
        JSONObject first = root.getJSONArray("sections").getJSONObject(0);
        root.put("sections", new JSONArray().put(first));
        assertThrows(JSONException.class, () -> ScheduleSettings.fromJsonStrict(root));
        root.getJSONArray("sections").put(first);
        assertThrows(JSONException.class, () -> ScheduleSettings.fromJsonStrict(root));
    }

    @Test public void sharePreservesTermLength() throws Exception {
        String code = TimetableShare.encode(Timetable.fromJsonStrict(table()), "张三", null);
        assertEquals(24, TimetableShare.decode(code).timetable.semester.totalWeeks);
    }

    @Test public void pendingIsNotFailureByCodeOrName() throws Exception {
        for (String score : new String[]{"待公布", "未录入", "缓考"}) {
            Grades grades = new Grades();
            Grades.SemesterGrades term = new Grades.SemesterGrades();
            grades.semesters.add(term);
            term.courses.add(Grades.CourseGrade.fromJson(new JSONObject()
                    .put("name", "测试课").put("code", "C").put("score", score)));
            grades.recomputeAll();
            for (String code : new String[]{"C", ""}) {
                assertEquals(PlanProgress.Status.IN_PROGRESS,
                        PlanProgress.index(grades, null).match(code, "测试课", "").status);
            }
            assertEquals(0, grades.summary.failedCount);
        }
    }

    @Test public void annotatedGradeAndNegation() throws Exception {
        for (String score : new String[]{"已通过", "及格(补考)", "合格（重修）", "通过（缓考通过）"})
            assertTrue(score, Grades.evaluatePassed(score, null));
        for (String score : new String[]{"不及格(补考)", "未通过", "不合格（重修）", "缓考"})
            assertFalse(score, Grades.evaluatePassed(score, null));
    }

    @Test public void missingPeriodBreaksRoomStreak() throws Exception {
        for (int i = 1; i < 10; i++) for (int k = i + 1; k <= 10; k++) {
            JSONArray periods = new JSONArray();
            for (int section : new int[]{i, k})
                periods.put(new JSONObject().put("period", "" + section).put("state", "free"));
            JSONObject room = new JSONObject().put("periods", periods);
            int expected = k == i + 1 ? 2 : 1;
            assertEquals(expected, SdjtuStudyFormat.evaluateStudy(room, "" + i, false, 0, null).streakSections);
            assertEquals(expected, SdjtuStudyFormat.evaluateTargetRange(room, i, i, null).streakSections);
        }
    }

    @Test public void exportPathsAndLogScrubbing() throws Exception {
        java.io.File dir = new java.io.File("exports");
        assertEquals("test.zip", ShareFiles.checkedFile(dir, "test.zip").getName());
        for (String name : new String[]{"a/b.zip", "a\\b.zip", ".", "..", ""})
            assertThrows(IllegalArgumentException.class, () -> ShareFiles.checkedFile(dir, name));
        String clean = DiagLog.scrub("2024000000 12345678 Cookie: SAMPLE\nAuthorization: EXAMPLE");
        for (String raw : new String[]{"2024000000", "12345678", "SAMPLE", "EXAMPLE"})
            assertFalse(clean.contains(raw));
    }

    @Test public void diagnosticAttachmentRemainsValidJson() throws Exception {
        JSONObject sample = new JSONObject().put("authorization", "SAMPLE")
                .put("rows", new JSONArray().put(2024000000).put("Cookie: EXAMPLE").put(5));
        DiagLog.scrubFields(sample, 0);
        String clean = sample.toString();
        assertFalse(clean.contains("SAMPLE"));
        assertFalse(clean.contains("EXAMPLE"));
        assertFalse(clean.contains("2024000000"));
        assertEquals(5, new JSONObject(clean).getJSONArray("rows").getInt(2));
    }

    @Test public void malformedFavoritesCannotClearExistingRooms() throws Exception {
        JSONObject widget = new JSONObject().put("favoriteRooms", "bad");
        JSONObject root = new JSONObject().put("widgetPrefs", widget);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(root));
        widget.put("favoriteRooms", new JSONArray().put("A101"));
        AppBackup.validateBeforeRestore(root);
    }

    @Test public void requireAuthenticManifestAndTrustedRoute() throws Exception {
        String site = "https://example.org", repo = "example/demo";
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair key = gen.generateKeyPair();
        JSONObject doc = new JSONObject().put("versionCode", 90).put("size", 123)
                .put("tag", "v1.8.1").put("pageUrl", "/").put("sha256", "a".repeat(64))
                .put("apkUrl", "/downloads/lvlv-v1.8.1.apk");
        assertNull(UpdateManifest.verified(doc.toString(), site, repo, key.getPublic()));
        Signature sig = Signature.getInstance("SHA256withRSA");
        for (boolean trusted : new boolean[]{true, false}) {
            if (!trusted) doc.put("apkUrl", "https://example.net/other.apk");
            byte[] payload = doc.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            sig.initSign(key.getPrivate());
            sig.update(payload);
            JSONObject wrapper = new JSONObject().put("signedPayload", Base64.getEncoder().encodeToString(payload))
                    .put("signature", Base64.getEncoder().encodeToString(sig.sign()));
            assertEquals(trusted, UpdateManifest.verified(wrapper.toString(), site, repo, key.getPublic()) != null);
            wrapper.put("signedPayload", "e30=");
            assertNull(UpdateManifest.verified(wrapper.toString(), site, repo, key.getPublic()));
        }
    }
}
