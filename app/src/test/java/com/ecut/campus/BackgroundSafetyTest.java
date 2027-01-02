package com.ecut.campus;

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.ExamCountdown;
import org.json.JSONObject;
import org.junit.Test;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

public class BackgroundSafetyTest {
    private static final class Reply extends HttpURLConnection {
        final byte[] body;
        boolean closed;
        Reply(byte[] bytes) { super(null); body = bytes; }
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(body) {
                @Override public void close() { closed = true; }
            };
        }
        @Override public String getHeaderField(String key) { return getRequestProperty(key); }
    }

    private static Reply reply(String value) { return new Reply(value.getBytes(StandardCharsets.UTF_8)); }

    @Test public void limitIsInclusiveButNotSilentTruncation() throws Exception {
        assertEquals("abcd", Http.readBody(reply("abcd"), 4));
        Reply over = reply("abcde");
        assertThrows(IOException.class, () -> Http.readBody(over, 4));
        assertTrue(over.closed);
    }

    @Test public void shortTransferIsNotACompleteTable() {
        Reply response = reply("<table></table>");
        response.setRequestProperty("Content-Length", "2000");
        assertThrows(IOException.class, () -> Http.readBody(response, 8192));
    }

    @Test public void corruptGzipClosesSourceEvenOnBadHeader() {
        Reply response = reply("bad");
        response.setRequestProperty("Content-Encoding", "gzip");
        assertThrows(IOException.class, () -> Http.readBody(response, 1024));
        assertTrue(response.closed);
    }

    private Reply gzip(String data) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream zip = new GZIPOutputStream(out)) { zip.write(data.getBytes(StandardCharsets.UTF_8)); }
        Reply response = new Reply(out.toByteArray());
        response.setRequestProperty("Content-Encoding", "gzip");
        response.setRequestProperty("Content-Length", String.valueOf(response.body.length));
        return response;
    }

    @Test public void compressedResponseIsLimitedAfterInflation() throws Exception {
        assertEquals("课表", Http.readBody(gzip("课表"), 6));
        Reply over = gzip("abc".repeat(500));
        assertThrows(IOException.class, () -> Http.readBody(over, 1000));
        assertTrue(over.closed);
    }

    @Test public void exactLimitStillValidatesGzipTrailer() throws Exception {
        Reply reply = gzip("12345");
        reply.body[reply.body.length-1] ^= 1;
        assertThrows(IOException.class, () -> Http.readBody(reply, 5));
    }

    @Test public void interruptedReadReleasesSource() {
        Reply response = reply("abc");
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedIOException.class, () -> Http.readBody(response, 1000)); }
        finally { Thread.interrupted(); }
        assertTrue(response.closed);
    }

    @Test public void rollbackClockSkipsDeliveredTodoAndKeepsNextSlot() {
        CourseTodo book = new CourseTodo();
        CourseTodo.Item todo = new CourseTodo.Item();
        todo.id = "fixture";
        todo.dueDate = "2027-01-15";
        book.items.add(todo);
        long now = CourseTodo.parseDueDayStart(todo.dueDate) - CourseTodo.ONE_DAY_MS;
        CourseTodo.DeadlineTrigger first = book.nextDeadlineReminder(now);
        Set<String> sent = new HashSet<>();
        sent.add(CourseTodo.triggerKey(first));
        var batch = book.pendingRemindersInWindow(now - 60000, now, sent);
        assertEquals(1,batch.size());
        assertTrue(batch.get(0).fireAtMillis > first.fireAtMillis);
        sent.add(CourseTodo.triggerKey(batch.get(0)));
        assertTrue(book.pendingRemindersInWindow(now - 60000, now, sent).isEmpty());
    }

    @Test public void rollbackClockSkipsOnlyDeliveredExam() throws Exception {
        var a = ExamCountdown.parseOne(new JSONObject().put("name","数学").put("time","2027-01-15 09:00-11:00"));
        var b = ExamCountdown.parseOne(new JSONObject().put("name","物理").put("time","2027-01-15 09:00-11:00"));
        long now = a.startMillis - 2*ExamCountdown.ONE_DAY_MS;
        var list = Arrays.asList(a,b);
        Set<String> sent = new HashSet<>();
        sent.add(ExamCountdown.triggerKey(ExamCountdown.nextReminder(list,now)));
        var batch = ExamCountdown.pendingRemindersInWindow(list,now-60000,now,sent);
        assertEquals(1,batch.size());
        assertSame(b,batch.get(0).entry);
        sent.add(ExamCountdown.triggerKey(batch.get(0)));
        assertEquals(a.startMillis-ExamCountdown.ONE_HOUR_MS,
                ExamCountdown.pendingRemindersInWindow(list,now-60000,now,sent).get(0).fireAtMillis);
    }

    @Test public void delayedAlarmIsUsefulUntilThreeMinutesAfterClassStarts() {
        long start = 20_000_000L;
        var item = new ClassReminder.ScheduledItem(start, start + 3600000, 480, "2027-01-15", null);
        var list = Collections.singletonList(item);
        var candidate = ClassReminder.selectNextCandidate(list, 20, start - 16 * 60000, null);
        assertTrue(candidate.latePending);
        assertEquals(start, candidate.start);
        assertNotNull(ClassReminder.selectNextCandidate(list,20,start+179999,null));
        assertNull(ClassReminder.selectNextCandidate(list,20,start+180001,null));
        assertNull(ClassReminder.selectNextCandidate(list,20,start,
                Collections.singleton(ClassReminder.reminderKey(start,20))));
    }

    @Test public void localDeadlineSurvivesSpringForwardAndFallBack() {
        TimeZone old = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            for (String day : new String[]{"2027-03-14", "2027-11-07"}) {
                CourseTodo book = new CourseTodo();
                CourseTodo.Item todo = new CourseTodo.Item();
                todo.id = "x";
                todo.dueDate = day;
                book.items.add(todo);
                var next = book.nextDeadlineReminder(CourseTodo.parseDueDayStart(day));
                Calendar time = Calendar.getInstance();
                time.setTimeInMillis(next.fireAtMillis);
                assertEquals(8, time.get(Calendar.HOUR_OF_DAY));
                assertEquals(30, time.get(Calendar.MINUTE));
            }
        } finally { TimeZone.setDefault(old); }
    }

    @Test public void excessiveGradePagesRejectedBeforeParsing() {
        String page = "<table id='dataList'><tr><td>数学</td></tr></table>";
        assertTrue(com.ecut.campus.data.QiangzhiGrades.parseHtmlDetailed(page.repeat(21)).truncated);
        assertTrue(com.ecut.campus.data.QiangzhiGrades.parseHtmlDetailed(
                "x".repeat(com.ecut.campus.data.QiangzhiGrades.MAX_TABLE_CHARS+1)).truncated);
    }

    @Test public void deadlineAndCancellationCloseResponseWithoutParsing() throws Exception {
        java.lang.reflect.Method read = Http.class.getDeclaredMethod("readBody",HttpURLConnection.class,
                int.class,boolean.class,Http.Options.class,long.class);
        read.setAccessible(true);
        Http.Options options = new Http.Options();
        options.cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        Reply delayed = reply("迟到");
        var timeout = assertThrows(java.lang.reflect.InvocationTargetException.class, () ->
                read.invoke(null,delayed,1024,false,options,System.nanoTime()-1));
        assertTrue(timeout.getCause() instanceof java.net.SocketTimeoutException);
        assertTrue(delayed.closed);
        Reply cancelled = reply("取消");
        options.cancelled.set(true);
        var stopped = assertThrows(java.lang.reflect.InvocationTargetException.class, () ->
                read.invoke(null,cancelled,1024,false,options,System.nanoTime()+1000000000L));
        assertTrue(stopped.getCause() instanceof InterruptedIOException);
        assertTrue(cancelled.closed);
    }
}
