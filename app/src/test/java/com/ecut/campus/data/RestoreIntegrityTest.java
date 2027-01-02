package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class RestoreIntegrityTest {
    private static JSONObject record(String data) throws JSONException {
        JSONObject absences = new JSONObject().put("absence_S", data);
        return new JSONObject().put("fun", new JSONObject().put("absences", absences));
    }

    @Test public void brokenSerializedAbsenceCannotEraseTheBook() throws Exception {
        for (String value : new String[]{"", "2", "{", "[]", "{C:3}", "{C:{missing:2}}",
                "{C:{a:-1}}", "{C:{a:1.5}}", "{C:{a:4294967296}}", "{C:{l:'two'}}"}) {
            assertThrows(value, JSONException.class, () -> AppBackup.validateBeforeRestore(record(value)));
        }
    }

    @Test public void validAbsenceAndOlderPartialCountsArePreserved() throws Exception {
        for (String value : new String[]{"{}", "{C:{a:2}}", "{C:{l:3,a:0,c:1}}"}) {
            AppBackup.validateBeforeRestore(record(value));
        }
    }

    @Test public void invalidSettingsMustNotTurnIntoDefaultValues() {
        for (String raw : new String[]{"{prefs:{nightMode:9}}","{prefs:{theme:null}}",
                "{prefs:{displayDays:6}}", "{prefs:{gradeNotifyPrivacy:-1}}",
                "{prefs:{showCourseCode:[]}}", "{widgetPrefs:{hideSeat:{}}}",
                "{widgetPrefs:{density:1.5}}","{fun:{tuition:[]}}"}) {
            assertThrows(raw, JSONException.class,
                    () -> AppBackup.validateBeforeRestore(new JSONObject(raw)));
        }
    }

    @Test public void partialSettingsAndUnknownFutureFieldsRemainAllowed() throws Exception {
        AppBackup.validateBeforeRestore(new JSONObject(
                "{prefs:{nightMode:0,gradeNotifyPrivacy:3,showCourseCode:true,extra:1},widgetPrefs:{hideSeat:true}}"));
    }

    @Test public void badTaskFieldsCannotSilentlyResetCompletionOrNotes() {
        for (String part : new String[]{"done:[]","remindBeforeClass:null","note:{}","dueDate:'2026-02-30'",
                "photos:['a.jpg','a.jpg']","photos:['.']"}) {
            assertThrows(part, JSONException.class, () -> AppBackup.validateTodos(
                    new JSONObject("{items:[{id:'A',title:'测试',"+part+"}]}")));
        }
    }

    private static JSONObject table() throws JSONException {
        return new JSONObject("{semester:{id:'S'},courses:[{name:'测试',key:'k',sessions:["
                + "{dayOfWeek:1,startSection:1,endSection:2,weeks:[1]}]}]}");
    }

    @Test public void rawImportCannotNormalizeBrokenFieldsAway() throws Exception {
        for (JSONObject bad : new JSONObject[]{table().put("adjusts","lost"),table().put("semester",42),
                table().put("adjusts", new JSONArray().put(5))}) {
            assertThrows(JSONException.class, () -> TimetableStore.importJson(bad.toString()));
        }
    }

    @Test public void moveOutsideTheGridCannotHideOriginalCourse() throws Exception {
        for (String part : new String[]{"toDay:8","toWeek:61","toStart:17","toStart:7,toEnd:2",
                "toTimeStart:'12:00',toTimeEnd:'11:00'", "toDay:1.5"}) {
            JSONObject bad = table().put("adjusts", new JSONArray(
                    "[{type:'move',courseKey:'k',week:1,day:1,"+part+"}]"));
            assertThrows(part, JSONException.class, () -> Timetable.fromJsonStrict(bad));
            assertThrows(part, JSONException.class, () -> TimetableStore.importJson(bad.toString()));
        }
    }

    @Test public void oldAdjustmentDefaultsAndValidMakeupStillLoad() throws Exception {
        JSONObject data = table().put("adjusts", new JSONArray("[{name:'测试',week:1,day:1},"
                + "{type:'move',courseKey:'k',week:1,day:1,toDay:2},"
                + "{type:'makeup',date:'2026-08-30',fromDate:'2026-08-26'}]"));
        assertEquals(3,TimetableStore.importJson(data.toString()).adjusts.size());
    }
    @Test public void oldSingleSectionWithoutEndStillWorks() throws Exception {
        JSONObject data = table();
        data.getJSONArray("courses").getJSONObject(0).getJSONArray("sessions").getJSONObject(0)
                .remove("endSection");
        assertEquals(1, TimetableStore.importJson(data.toString()).courses.get(0).sessions.get(0).endSection);
    }

    @Test public void unfinishedShareStreamCannotReplaceAnExistingClassmate() throws Exception {
        java.util.zip.Deflater deflater = new java.util.zip.Deflater(6, true);
        try {
            byte[] buf = new byte[256];
            deflater.setInput("{\"c\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            int n = deflater.deflate(buf, 0, buf.length, java.util.zip.Deflater.SYNC_FLUSH);
            assertTrue(n > 0);
            String code = TimetableShare.PREFIX + TimetableShare.B64.encode(java.util.Arrays.copyOf(buf, n));
            assertNull(TimetableShare.decode(code));
        } finally {
            deflater.end();
        }
    }

    @Test public void cannotGenerateShareCodeBeyondOwnReaderLimit() {
        assertThrows(JSONException.class, () -> TimetableShare.encode(new Timetable(), "张".repeat(180000)));
    }

    @Test public void invalidWidgetSettingsDoNotOverrideExistingLayout() {
        for (String part : new String[]{"style:99", "cornerDp:1", "smartPriority:-1","density:9"}) {
            assertThrows(part, JSONException.class, () ->
                    AppBackup.validateBeforeRestore(new JSONObject("{widgetPrefs:{"+part+"}}")));
        }
    }
    @Test public void partialPortalWeekRangeCannotReplaceTheOriginalTimetable() throws Exception {
        String html = QiangzhiSourceTest.fixture("fixtures/qiangzhi/xskb_list-sample.html");
        QiangzhiSource.Result result = QiangzhiSource.parseHtml(html.replace("1-16(周)", "1-16,61(周)"));
        assertTrue(result.courseCount > 0);
        assertTrue(result.failedWeekExpr > 0);
        assertFalse(result.ok());
    }
}
