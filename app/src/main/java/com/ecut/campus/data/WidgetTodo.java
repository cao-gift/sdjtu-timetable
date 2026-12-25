package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * #02 桌面小组件「作业待办清单」纯 Java 数据模型（无 Android 依赖，便于 JVM 单测）。
 *
 * - 未完成作业按截止日期自动升序（已逾期自动置顶）；
 * - 支持全部课程或按课程过滤；
 * - 支持最近勾选后的短时间撤销提示（默认 60 秒内显示「撤销」）。
 */
public final class WidgetTodo {

    public static final int URGENCY_OVERDUE = 3;
    public static final int URGENCY_TODAY = 2;
    public static final int URGENCY_TOMORROW = 1;
    public static final int URGENCY_NORMAL = 0;
    public static final int URGENCY_DONE = -1;

    public static final long UNDO_WINDOW_MS = 60_000L;

    private WidgetTodo() {}

    public static final class Row {
        public String id = "";
        public String title = "";
        public String courseName = "";
        public String dueLabel = "";
        public int urgency = URGENCY_NORMAL;
        public boolean done = false;
    }

    public static final class Card {
        public String headerTitle = "待办作业";
        public String countLabel = "0 项";
        public int pendingCount = 0;
        public int overdueCount = 0;
        public int todayCount = 0;
        public int more = 0;
        public boolean canUndo = false;
        public String undoId = "";
        public String undoLabel = "";
        public String emptyNote = "";
        public final List<Row> rows = new ArrayList<>();
    }

    /** 校验某实例发起的桌面撤销是否有效（任务仍处于已完成态且未超过 60 秒撤销窗口，#138）。 */
    public static boolean canPerformUndo(CourseTodo book, String undoId,
                                         long completedAtMs, long expireAtMs, long nowMs) {
        if (book == null || undoId == null || undoId.isEmpty()) return false;
        if (completedAtMs <= 0L || expireAtMs <= completedAtMs) return false;
        if (nowMs < completedAtMs || nowMs > expireAtMs) return false;
        CourseTodo.Item it = book.findById(undoId);
        return it != null && it.done;
    }

    public static Card build(CourseTodo book,
                             long nowMs,
                             int cap,
                             String courseFilter,
                             String recentDoneId,
                             long recentDoneAtMs) {
        Card c = new Card();
        String filter = courseFilter == null ? "" : courseFilter.trim();
        c.headerTitle = filter.isEmpty() ? "待办作业" : (filter + " · 作业");

        List<CourseTodo.Item> pending = new ArrayList<>();
        if (book != null) {
            List<CourseTodo.Item> src = filter.isEmpty()
                    ? book.allPending()
                    : book.pendingForCourse(filter);
            pending.addAll(src);
        }

        // 检查最近桌面勾选是否仍在撤销窗口内
        if (book != null && recentDoneId != null && !recentDoneId.isEmpty()
                && recentDoneAtMs > 0L && nowMs >= recentDoneAtMs
                && (nowMs - recentDoneAtMs) <= UNDO_WINDOW_MS) {
            CourseTodo.Item doneItem = book.findById(recentDoneId);
            if (doneItem != null && doneItem.done) {
                c.canUndo = true;
                c.undoId = doneItem.id;
                c.undoLabel = "已完成「" + doneItem.title + "」";
            }
        }

        c.pendingCount = pending.size();
        for (CourseTodo.Item it : pending) {
            int d = CourseTodo.daysUntilDue(it, nowMs);
            if (d < 0) c.overdueCount++;
            else if (d == 0) c.todayCount++;
        }
        c.countLabel = c.pendingCount + " 项";

        if (pending.isEmpty()) {
            c.emptyNote = filter.isEmpty()
                    ? "当前没有未完成作业 · 点击右上角 ＋ 快速添加"
                    : ("「" + filter + "」暂无待办 · 点击 ＋ 添加");
            return c;
        }

        int limit = Math.max(1, cap);
        int shown = Math.min(limit, pending.size());
        c.more = pending.size() - shown;
        for (int i = 0; i < shown; i++) {
            CourseTodo.Item it = pending.get(i);
            Row r = new Row();
            r.id = it.id;
            r.title = it.title;
            r.courseName = it.courseName;
            r.done = it.done;
            int d = CourseTodo.daysUntilDue(it, nowMs);
            if (it.done) {
                r.urgency = URGENCY_DONE;
            } else if (d < 0) {
                r.urgency = URGENCY_OVERDUE;
            } else if (d == 0) {
                r.urgency = URGENCY_TODAY;
            } else if (d == 1) {
                r.urgency = URGENCY_TOMORROW;
            } else {
                r.urgency = URGENCY_NORMAL;
            }
            String due = CourseTodo.dueLabel(it, nowMs);
            if (due.isEmpty()) {
                r.dueLabel = r.courseName.isEmpty() ? "未设截止日" : r.courseName;
            } else if (filter.isEmpty() && !r.courseName.isEmpty()) {
                r.dueLabel = due + " · " + r.courseName;
            } else {
                r.dueLabel = due;
            }
            c.rows.add(r);
        }
        return c;
    }
}
