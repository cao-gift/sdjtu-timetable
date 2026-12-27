package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 交院旧版强智「培养方案 / 考试安排 / 查空教室」纯 HTTP 直连解析器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 *
 * 与前端 JS 阅读器（sdjtu-plan.js / sdjtu-exams.js / sdjtu-rooms.js）保持完全一致的 JSON 输出结构，
 * 任何动态脚本依赖、联动未命中或结构不识别均明确返回 null / fallback，由调用方无缝回退隐藏 WebView。
 */
public final class SdjtuDirectStudyParser {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
    private static final Pattern TAG_STRIP = Pattern.compile("<[^>]+>");
    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", FLAGS);
    private static final Pattern SELECT = Pattern.compile("<select\\b([^>]*)>(.*?)</select>", FLAGS);
    private static final Pattern OPTION = Pattern.compile("<option\\b([^>]*)>(.*?)(?=<option\\b|</select>|$)", FLAGS);
    private static final Pattern INPUT = Pattern.compile("<input\\b([^>]*)>", FLAGS);
    private static final Pattern ANCHOR = Pattern.compile("<a\\b([^>]*)>(.*?)</a>", FLAGS);
    private static final Pattern TABLE = Pattern.compile("<table\\b([^>]*)>(.*?)</table>", FLAGS);
    private static final Pattern TR = Pattern.compile("<tr\\b[^>]*>(.*?)(?=<tr\\b|</table>|$)", FLAGS);
    private static final Pattern CELL = Pattern.compile("<(t[dh])\\b([^>]*)>(.*?)(?=<t[dh]\\b|</tr>|$)", FLAGS);
    private static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z0-9_:-]+)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+)))?", FLAGS);
    private static final Pattern TERM_TEXT = Pattern.compile(
            "(\\d{4})[-—–－~～至/](\\d{4})(?:学年)?(?:度)?(?:第|[-—–－/])?([一二三123])(?:学期)?");
    private static final Pattern EMPTY_EXAM_TEXT = Pattern.compile(
            "^(?:(?:无|暂无|没有|未查询到|未找到)(?:任何|相关|符合(?:查询)?条件的)?(?:考试(?:安排|信息|记录|数据)?|随堂考试(?:安排|信息)?|数据|记录)|共0条(?:记录)?)[。！!]?$");
    private static final Pattern EMPTY_PLAN_TEXT = Pattern.compile(
            "^(?:暂无培养方案|未设置培养方案|暂无计划课程|没有培养方案数据)[。！!]?$");
    private static final Pattern EMPTY_ROOM_TEXT = Pattern.compile(
            "^(?:暂无(?:教室|数据|记录)|没有符合条件的(?:教室|记录)|未查询到(?:符合条件的)?(?:教室|数据|记录)|无教室记录)[。！!]?$");
    private static final Pattern ROOM_FREE_WORD = Pattern.compile("^(?:空闲(?:教室)?|完全空闲|未占用|可用|未排课)$");
    private static final Pattern ROOM_BUSY_WORD = Pattern.compile("^(?:已?占用|已排课|被?借用|上课中|使用中|停用|维修|封闭)$");
    private static final Pattern ROOM_WEEK_RANGES = Pattern.compile(
            "(?:第)?(\\d{1,2}(?:-\\d{1,2})?(?:,\\d{1,2}(?:-\\d{1,2})?)*)(单|双)?周(?:\\((单|双)(?:周)?\\)|(单|双)周)?");
    private static final Pattern DAY_HEADER_SLOT = Pattern.compile(
            "^((?:星期|周|礼拜)[一二三四五六日天1-7])(?:[（(]?((?:第)?[\\d,，、\\-－–~至]+(?:小节|节))[）)]?)?$");
    private static final Pattern ROOM_NAME_HEADER = Pattern.compile(
            "^(?:教室(?:名称|名|号|编号)?|场地(?:名称|名|编号)|上课地点)$");
    private static final Pattern ROOM_STATUS_HEADER = Pattern.compile(
            "^(?:状态|使用状态|占用状态|教室状态|排课状态)$");

    private static final String[] DAYS = {"", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};

    private SdjtuDirectStudyParser() {}

    // ========================== 通用辅助 ==========================

    public static final class OptionItem {
        public final String value;
        public final String label;
        public final boolean selected;
        public final boolean disabled;

        public OptionItem(String value, String label, boolean selected, boolean disabled) {
            this.value = value == null ? "" : value;
            this.label = label == null ? "" : label;
            this.selected = selected;
            this.disabled = disabled;
        }
    }

    public static final class SelectField {
        public final String name;
        public final String id;
        public final String label;
        public final boolean disabled;
        public final boolean hasOnChange;
        public final List<OptionItem> options;

        SelectField(String name, String id, String label, boolean disabled,
                    boolean hasOnChange, List<OptionItem> options) {
            this.name = name;
            this.id = id;
            this.label = label;
            this.disabled = disabled;
            this.hasOnChange = hasOnChange;
            this.options = options;
        }

        public String key() {
            return !name.isEmpty() ? name : id;
        }

        public OptionItem selectedOption() {
            for (OptionItem o : options) if (o.selected && !o.disabled) return o;
            for (OptionItem o : options) if (!o.disabled) return o;
            return null;
        }
    }

    /** 将相对/根相对教务链接规范化为带 WebVPN 前缀的完整 HTTPS URL，非本校 HTTPS 返回空串。 */
    public static String resolveAcademicUrl(String pageUrl, String raw) {
        if (pageUrl == null || pageUrl.isEmpty()) return "";
        String target = raw == null ? "" : decodeEntities(raw).trim();
        if (target.isEmpty() || target.startsWith("#") || target.toLowerCase(Locale.ROOT).startsWith("javascript:")) {
            return "";
        }
        try {
            URI base = URI.create(pageUrl);
            String academicBase = SdjtuPortal.academicBase(pageUrl);
            if (!academicBase.isEmpty() && target.toLowerCase(Locale.ROOT).startsWith("/jsxsd/")) {
                String resolved = academicBase + target.substring("/jsxsd/".length());
                return SdjtuPortal.isSchoolUrl(resolved) ? resolved : "";
            }
            URI resolved = base.resolve(target);
            String url = resolved.toString();
            if (!SdjtuPortal.isSchoolUrl(url)) return "";
            if (!academicBase.isEmpty() && resolved.getRawPath() != null
                    && resolved.getRawPath().toLowerCase(Locale.ROOT).startsWith("/jsxsd/")) {
                String rebuilt = academicBase + resolved.getRawPath().substring("/jsxsd/".length())
                        + (resolved.getRawQuery() != null ? "?" + resolved.getRawQuery() : "");
                return SdjtuPortal.isSchoolUrl(rebuilt) ? rebuilt : "";
            }
            return url;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    public static String encodeFormBody(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() == null || e.getKey().isEmpty()) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue() == null ? "" : e.getValue()));
        }
        return sb.toString();
    }

    // ========================== 1. 菜单发现（考试 / 培养方案 / 空教室） ==========================

    public static final class MenuLinks {
        public String examFinalUrl = "";
        public String examEarlyUrl = "";
        public String planUrl = "";
        public String roomsUrl = "";
        public final List<String> frameUrls = new ArrayList<>();
    }

    private static final Pattern FRAME_SRC = Pattern.compile(
            "<(?:i?frame)\\b([^>]*)>", FLAGS);

    /** 从 xsMain.jsp 或子菜单 HTML 中提取考试、培养方案、空教室入口链接与同源 frame 地址。 */
    public static MenuLinks extractMenuLinks(String html, String pageUrl) {
        MenuLinks out = new MenuLinks();
        if (html == null || html.isEmpty() || pageUrl == null) return out;
        Matcher fm = FRAME_SRC.matcher(html);
        while (fm.find()) {
            Map<String, String> attrs = parseAttrs(fm.group(1));
            String src = resolveAcademicUrl(pageUrl, attrs.get("src"));
            if (!src.isEmpty() && src.contains("/jsxsd/") && !out.frameUrls.contains(src)) {
                out.frameUrls.add(src);
            }
        }
        Matcher am = ANCHOR.matcher(html);
        while (am.find()) {
            Map<String, String> attrs = parseAttrs(am.group(1));
            String href = resolveAcademicUrl(pageUrl, attrs.get("href"));
            if (href.isEmpty() || !href.contains("/jsxsd/")) continue;
            String text = compact(stripTags(am.group(2)));
            String title = compact(attrs.getOrDefault("title", ""));
            String label = !text.isEmpty() ? text : title;
            if (out.examFinalUrl.isEmpty() && "考试安排查询".equals(label)) {
                out.examFinalUrl = href;
            } else if (out.examEarlyUrl.isEmpty() && ("随堂考试查询".equals(label) || "随堂考信息查询".equals(label))) {
                out.examEarlyUrl = href;
            } else if (out.planUrl.isEmpty()
                    && (label.contains("培养方案执行计划") || label.contains("培养方案明细") || label.contains("培养方案查询")
                    || href.matches("(?i).*/jsxsd/pyfa/(?:pyfa_query|topyfamx)(?:\\.(?:do|jsp))?/?"))) {
                out.planUrl = href;
            } else if (out.roomsUrl.isEmpty()
                    && ("教室课表查询".equals(label) || "空闲教室查询".equals(label) || "空教室查询".equals(label)
                    || href.matches("(?i).*/jsxsd/(?:kbcx/kbxx_classroom|kbxx/jsjy_query)(?:\\.(?:do|jsp))?/?"))) {
                out.roomsUrl = href;
            }
        }
        return out;
    }

    // ========================== 2. 培养方案（PLAN） ==========================

    public static final class PlanPage {
        public JSONObject data; // 若直接含课程表则非空
        public String postUrl = "";
        public final Map<String, String> postParams = new LinkedHashMap<>();
        public String planChoice = "";
        public JSONArray planChoices = new JSONArray();

        public boolean hasData() { return data != null; }
        public boolean hasForm() { return !postUrl.isEmpty(); }
    }

    private static final Map<String, List<String>> PLAN_FIELDS = new LinkedHashMap<>();
    static {
        PLAN_FIELDS.put("name", Arrays.asList("课程名称", "课程名", "课程/环节名称", "课程（环节）名称"));
        PLAN_FIELDS.put("code", Arrays.asList("课程编号", "课程代码", "课程编码", "课程号", "课号"));
        PLAN_FIELDS.put("system", Arrays.asList("课程体系", "体系", "课程模块", "课程类别", "课程分类"));
        PLAN_FIELDS.put("group", Arrays.asList("选课组", "课程组"));
        PLAN_FIELDS.put("term", Arrays.asList("开设学期", "建议修读学期", "建议学期", "开课学期",
                "开设学年学期", "学年学期", "修读学期", "学期安排", "学期"));
        PLAN_FIELDS.put("credit", Arrays.asList("学分", "课程学分"));
        PLAN_FIELDS.put("hours", Arrays.asList("总学时", "总课时", "学时"));
        PLAN_FIELDS.put("nature", Arrays.asList("课程性质", "性质", "类别"));
        PLAN_FIELDS.put("kind", Arrays.asList("课程属性", "属性"));
        PLAN_FIELDS.put("status", Arrays.asList("完成情况", "修读状态", "修读情况", "修读结果"));
    }

    private static final Pattern PLAN_TERM_HEADING = Pattern.compile(
            "^(?:第[一二三四五六七八九十0-9]+学期|[0-9]{4}[-～][0-9]{4}[-－][12])$");

    /** 解析培养方案页面：识别老版查询表单（需 POST）或直接提取课程表。 */
    public static PlanPage parsePlanPage(String html, String pageUrl, String requestedPlanChoice) {
        PlanPage out = new PlanPage();
        if (html == null || html.isEmpty()) return out;

        String initialSelectedChoice = "";
        // 先检查是否含旧版培养方案执行计划查询表单（pyfa_query）
        Matcher fm = FORM.matcher(html);
        while (fm.find()) {
            Map<String, String> fAttrs = parseAttrs(fm.group(1));
            String fBody = fm.group(2);
            String actionUrl = resolveAcademicUrl(pageUrl, fAttrs.get("action"));
            if (actionUrl.isEmpty() || !actionUrl.matches("(?i).*/jsxsd/pyfa/pyfa_query(?:\\.(?:do|jsp))?/?.*")) {
                continue;
            }
            List<SelectField> selects = extractSelects(fBody);
            SelectField termSel = null;
            for (SelectField s : selects) {
                if (!s.disabled && s.key().matches("(?i)(?:xnxq01id|xnxqh|xq01id|kcxq|xueqi)")) {
                    termSel = s;
                    break;
                }
            }
            OptionItem chosenOpt = null;
            OptionItem initialOpt = null;
            JSONArray choices = new JSONArray();
            if (termSel != null) {
                List<OptionItem> usable = new ArrayList<>();
                for (OptionItem o : termSel.options) {
                    String lbl = clean(o.label);
                    if (o.disabled || lbl.isEmpty() || compact(lbl).contains("请选择")) continue;
                    usable.add(o);
                    if (o.selected && initialOpt == null) initialOpt = o;
                    try {
                        String title = "开课学期 · " + lbl;
                        choices.put(new JSONObject().put("value", title).put("label", title));
                    } catch (JSONException ignored) {}
                }
                if (initialOpt == null && !usable.isEmpty()) initialOpt = usable.get(0);
                if (initialOpt != null) initialSelectedChoice = "开课学期 · " + clean(initialOpt.label);
                for (OptionItem o : usable) {
                    if (requestedPlanChoice != null && !requestedPlanChoice.isEmpty()
                            && ("开课学期 · " + clean(o.label)).equals(requestedPlanChoice)) {
                        chosenOpt = o;
                        break;
                    }
                }
                if (chosenOpt == null) {
                    for (OptionItem o : usable) {
                        if (compact(o.label).matches("^(?:全部(?:学期)?|所有学期|不限)$")) {
                            chosenOpt = o;
                            break;
                        }
                    }
                }
                if (chosenOpt == null) {
                    for (OptionItem o : usable) if (o.selected) { chosenOpt = o; break; }
                }
                if (chosenOpt == null && !usable.isEmpty()) chosenOpt = usable.get(0);
            }
            out.planChoices = choices;
            out.planChoice = chosenOpt != null ? "开课学期 · " + clean(chosenOpt.label) : "";

            // 收集表单所有字段
            collectFormDefaults(fBody, out.postParams);
            if (termSel != null && chosenOpt != null) {
                out.postParams.put(termSel.key(), chosenOpt.value);
            }
            out.postUrl = actionUrl;
            break;
        }

        // 若页面本身已包含课程表，仅当页面当前选中项与目标选项一致时才直接复用，
        // 否则必须按新选中的 planChoice 发 POST（修复旧版拿 out.planChoice 自比恒为 false 的 Bug）
        JSONArray courses = parsePlanCourses(html);
        boolean needResubmit = out.hasForm()
                && !out.planChoice.isEmpty()
                && !out.planChoice.equals(initialSelectedChoice);
        if (courses.length() > 0 && !needResubmit) {
            try {
                out.data = new JSONObject()
                        .put("courses", courses)
                        .put("planChoice", out.planChoice)
                        .put("planChoices", out.planChoices);
            } catch (JSONException ignored) {}
        } else if (courses.length() == 0 && !out.hasForm() && EMPTY_PLAN_TEXT.matcher(compact(stripTags(html))).find()) {
            try {
                out.data = new JSONObject()
                        .put("courses", new JSONArray())
                        .put("planChoice", out.planChoice)
                        .put("planChoices", out.planChoices);
            } catch (JSONException ignored) {}
        }
        return out;
    }

    /** 从培养方案结果 HTML 中解析课程列表（支持嵌套表中的 #mxh、rowspan 与分组表头）。 */
    public static JSONArray parsePlanCourses(String html) {
        JSONArray out = new JSONArray();
        if (html == null || html.isEmpty()) return out;
        List<String> tables = extractInnermostTables(html);
        // 优先含 #mxh 的表，其次任何含「课程名称」表头的课程表
        for (String tbl : tables) {
            if (!tbl.toLowerCase(Locale.ROOT).contains("id=\"mxh\"")
                    && !tbl.toLowerCase(Locale.ROOT).contains("id='mxh'")) continue;
            JSONArray rows = parseSinglePlanTable(tbl);
            if (rows.length() > 0) return rows;
        }
        for (String tbl : tables) {
            JSONArray rows = parseSinglePlanTable(tbl);
            if (rows.length() > 0) return rows;
        }
        return out;
    }

    private static JSONArray parseSinglePlanTable(String tableHtml) {
        JSONArray items = new JSONArray();
        List<List<RawCell>> rawRows = parseTableRows(tableHtml);
        int start = -1;
        for (int i = 0; i < rawRows.size(); i++) {
            for (RawCell c : rawRows.get(i)) {
                if ("name".equals(planFieldFor(c.text))) {
                    start = i;
                    break;
                }
            }
            if (start >= 0) break;
        }
        if (start < 0) return items;

        Map<Integer, SpanCell> spans = new LinkedHashMap<>();
        Map<String, Integer> cols = new LinkedHashMap<>();
        boolean header = true;
        String sectionTerm = "";

        for (int idx = start; idx < rawRows.size(); idx++) {
            int y = idx - start;
            List<RawCell> cells = rawRows.get(idx);
            Map<Integer, RawCell> grid = new LinkedHashMap<>();
            for (Map.Entry<Integer, SpanCell> e : spans.entrySet()) {
                if (e.getValue().until > y) grid.put(e.getKey(), e.getValue().cell);
            }
            int x = 0;
            for (RawCell cell : cells) {
                while (grid.containsKey(x)) x++;
                int cs = Math.max(1, cell.colSpan);
                int rs = cell.rowSpan == 0 ? rawRows.size() : Math.max(1, cell.rowSpan);
                for (int n = 0; n < cs; n++, x++) {
                    grid.put(x, cell);
                    spans.put(x, new SpanCell(cell, y + rs));
                }
            }
            if (header && (y == 0 || isPlanHeaderRow(cells))) {
                for (Map.Entry<Integer, RawCell> e : grid.entrySet()) {
                    String key = planFieldFor(e.getValue().text);
                    if (key != null) cols.put(key, e.getKey());
                }
                continue;
            }
            header = false;
            if (cells.size() == 1 && cells.get(0).colSpan > 1) {
                String heading = compact(cells.get(0).text);
                sectionTerm = PLAN_TERM_HEADING.matcher(heading).matches() ? heading : "";
                continue;
            }
            Integer nameCol = cols.get("name");
            if (nameCol == null || cols.size() < 2) continue;
            RawCell nameCell = grid.get(nameCol);
            if (nameCell == null || nameCell.colSpan != 1) continue;
            boolean isSummary = false;
            for (RawCell c : cells) {
                if (clean(c.text).matches("^(?:合计|小计|总计)(?:$|[\\s:：（(]).*")) {
                    isSummary = true;
                    break;
                }
            }
            if (isSummary) continue;

            String name = clean(nameCell.text);
            if (name.isEmpty() || "name".equals(planFieldFor(name))
                    || name.matches("^(?:没有|暂无).*(?:数据|记录)$")) continue;
            try {
                JSONObject item = new JSONObject();
                for (Map.Entry<String, Integer> e : cols.entrySet()) {
                    RawCell c = grid.get(e.getValue());
                    item.put(e.getKey(), c == null ? "" : clean(c.text));
                }
                if (item.optString("term").isEmpty() && !sectionTerm.isEmpty()) {
                    item.put("term", sectionTerm);
                }
                items.put(item);
            } catch (JSONException ignored) {}
        }
        return items;
    }

    private static boolean isPlanHeaderRow(List<RawCell> cells) {
        for (RawCell c : cells) {
            if ("th".equals(c.tag)) continue;
            String txt = compact(c.text);
            if (txt.isEmpty() || planFieldFor(txt) != null || txt.matches(".*(?:学时|课时)$")) continue;
            return false;
        }
        return true;
    }

    private static String planFieldFor(String rawText) {
        String key = compact(rawText).replaceAll("[：:]$", "");
        if (key.isEmpty()) return null;
        for (Map.Entry<String, List<String>> e : PLAN_FIELDS.entrySet()) {
            if (e.getValue().contains(key)) return e.getKey();
        }
        return null;
    }

    // ========================== 3. 考试安排（EXAMS） ==========================

    public static final class ExamFormRequest {
        public final String postUrl;
        public final String term;
        public final Map<String, String> params;

        ExamFormRequest(String postUrl, String term, Map<String, String> params) {
            this.postUrl = postUrl;
            this.term = term;
            this.params = params;
        }
    }

    public static final class ExamPageResult {
        public final JSONArray exams = new JSONArray();
        public boolean confirmedEmpty;
        public boolean valid;
        public String nextPageUrl = "";
        public boolean requiresBrowser;
    }

    /** 解析考试查询表单（期末 / 提前期末考试）；遇到脚本动态改 action 时返回 null 交由 WebView 兜底。 */
    public static ExamFormRequest parseExamForm(String html, String pageUrl, boolean isEarly, String wantedTerm) {
        if (html == null || html.isEmpty() || pageUrl == null) return null;
        String desiredCategory = isEarly ? "提前期末考试" : "期末";
        String categoryLabel = isEarly ? "考试类型" : "学期类别";

        Matcher fm = FORM.matcher(html);
        while (fm.find()) {
            Map<String, String> fAttrs = parseAttrs(fm.group(1));
            String fBody = fm.group(2);
            List<SelectField> selects = extractSelects(fBody);
            SelectField termSel = null;
            for (SelectField s : selects) {
                if (s.disabled) continue;
                if (compact(s.label).contains("学年学期") || hasAnyTermOption(s)) {
                    termSel = s;
                    break;
                }
            }
            if (termSel == null) continue;
            SelectField catSel = null;
            for (SelectField s : selects) {
                if (s == termSel || s.disabled) continue;
                if (compact(s.label).contains(categoryLabel) || hasExactOption(s, desiredCategory)) {
                    catSel = s;
                    break;
                }
            }
            if (catSel == null) continue;

            // 必须具备明确的非脚本 action URL
            String rawAction = fAttrs.get("action");
            String actionUrl = resolveAcademicUrl(pageUrl, rawAction);
            if (actionUrl.isEmpty() || !actionUrl.contains("/jsxsd/")) return null;

            String normWanted = normalizeTerm(wantedTerm);
            OptionItem chosenTerm = null;
            if (!normWanted.isEmpty()) {
                for (OptionItem o : termSel.options) {
                    if (!o.disabled && normWanted.equals(normalizeTerm(o.label))) {
                        chosenTerm = o;
                        break;
                    }
                }
            } else {
                chosenTerm = termSel.selectedOption();
            }
            String termValueStr = chosenTerm != null ? normalizeTerm(chosenTerm.label) : "";
            if (termValueStr.isEmpty() || (!normWanted.isEmpty() && !normWanted.equals(termValueStr))) {
                return null;
            }
            OptionItem chosenCat = null;
            for (OptionItem o : catSel.options) {
                if (!o.disabled && desiredCategory.equals(compact(o.label))) {
                    chosenCat = o;
                    break;
                }
            }
            if (chosenCat == null) return null;

            Map<String, String> params = new LinkedHashMap<>();
            collectFormDefaults(fBody, params);
            params.put(termSel.key(), chosenTerm.value);
            params.put(catSel.key(), chosenCat.value);
            return new ExamFormRequest(actionUrl, termValueStr, params);
        }
        return null;
    }

    private static final Pattern EXAM_COL_NAME = Pattern.compile("^(?:课程名称|课程名|课程|考试课程(?:名称)?|考试科目(?:名称)?|科目(?:名称)?)$");
    private static final Pattern EXAM_COL_CODE = Pattern.compile("^(?:课程编号|课程编码|课程号|课程代码|科目代码)$");
    private static final Pattern EXAM_COL_TIME = Pattern.compile("^(?:考试时间|考试具体时间|考试时间段|考试时段|考试起止时间|考试安排时间|时间|时间段|起止时间)$");
    private static final Pattern EXAM_COL_DATE = Pattern.compile("^(?:考试日期|考试日|日期)$");
    private static final Pattern EXAM_COL_START = Pattern.compile("^(?:考试)?(?:开始|起始)时间$");
    private static final Pattern EXAM_COL_END = Pattern.compile("^(?:考试)?结束时间$");
    private static final Pattern EXAM_COL_ROOM = Pattern.compile("^(?:考试地点|考场地点|考试教室|教室(?:名称)?|考试场地|场地名称|考场(?:名称)?|地点)$");
    private static final Pattern EXAM_COL_SEAT = Pattern.compile("^(?:座位号(?:码)?|座位|座次号?|考位号|考试座位号)$");
    private static final Pattern EXAM_COL_INVIGILATOR = Pattern.compile("^(?:监考老师|监考教师|监考人员|监考人|监考)$");
    private static final Pattern EXAM_PLACEHOLDER = Pattern.compile("^(?:[-—–－]+|无|暂无|null|undefined)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXAM_CLOCK_DASH = Pattern.compile("(\\d:\\d\\d)\\s*([-–—~～])\\s*(\\d)");

    /** 解析考试安排结果页 HTML（含空表判定与下一页链接提取）。 */
    public static ExamPageResult parseExamResult(String html, String pageUrl) {
        ExamPageResult out = new ExamPageResult();
        if (html == null || html.isEmpty()) return out;

        for (String tbl : extractInnermostTables(html)) {
            List<List<RawCell>> rows = parseTableRows(tbl);
            Map<String, Integer> cols = null;
            int start = -1;
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Integer> map = new LinkedHashMap<>();
                List<RawCell> row = rows.get(i);
                for (int c = 0; c < row.size(); c++) {
                    String k = compact(row.get(c).text).replaceAll("[:：]", "");
                    if (EXAM_COL_NAME.matcher(k).matches()) map.put("name", c);
                    else if (EXAM_COL_CODE.matcher(k).matches()) map.put("code", c);
                    else if (EXAM_COL_TIME.matcher(k).matches()) map.put("time", c);
                    else if (EXAM_COL_DATE.matcher(k).matches()) map.put("date", c);
                    else if (EXAM_COL_START.matcher(k).matches()) map.put("start", c);
                    else if (EXAM_COL_END.matcher(k).matches()) map.put("end", c);
                    else if (EXAM_COL_ROOM.matcher(k).matches()) map.put("room", c);
                    else if (EXAM_COL_SEAT.matcher(k).matches()) map.put("seat", c);
                    else if (EXAM_COL_INVIGILATOR.matcher(k).matches()) map.put("invigilator", c);
                }
                if (map.containsKey("name") && map.size() >= 2) {
                    cols = map;
                    start = i + 1;
                    break;
                }
            }
            if (cols == null) continue;
            out.valid = true;
            int countBefore = out.exams.length();
            boolean emptyTable = false;
            for (int i = start; i < rows.size(); i++) {
                List<RawCell> cells = rows.get(i);
                StringBuilder rowText = new StringBuilder();
                for (RawCell c : cells) rowText.append(c.text);
                if (EMPTY_EXAM_TEXT.matcher(compact(rowText.toString())).matches()) {
                    emptyTable = out.confirmedEmpty = true;
                    continue;
                }
                if (cells.size() <= 1) continue;
                String name = readExamCell(cells, cols.get("name"));
                if (name.isEmpty() || EXAM_COL_NAME.matcher(compact(name)).matches()) continue;
                String time = cleanExamTime(readExamCell(cells, cols.get("time")));
                if (time.isEmpty()) {
                    String s = cleanExamTime(readExamCell(cells, cols.get("start")));
                    String e = cleanExamTime(readExamCell(cells, cols.get("end")));
                    if (!s.isEmpty() && !e.isEmpty()) time = s + "–" + e;
                    else if (!s.isEmpty()) time = s;
                    else if (!e.isEmpty()) time = "开考待定，结束 " + e;
                }
                String date = cleanExamOptional(readExamCell(cells, cols.get("date")));
                if (!date.isEmpty() && !time.contains(date)) time = cleanExamTime(date + " " + time);
                try {
                    JSONObject item = new JSONObject().put("name", name);
                    putIfNonEmpty(item, "code", cleanExamOptional(readExamCell(cells, cols.get("code"))));
                    putIfNonEmpty(item, "time", time);
                    putIfNonEmpty(item, "room", cleanExamOptional(readExamCell(cells, cols.get("room"))));
                    putIfNonEmpty(item, "seat", cleanExamOptional(readExamCell(cells, cols.get("seat"))));
                    putIfNonEmpty(item, "invigilator", cleanExamInvigilator(readExamCell(cells, cols.get("invigilator"))));
                    out.exams.put(item);
                } catch (JSONException ignored) {}
            }
            // 同一页可能按类别拆表。遇到缺失内容的表，不能只用其他表的结果覆盖完整缓存。
            if (!emptyTable && countBefore == out.exams.length()) out.requiresBrowser = true;
        }

        if (!out.valid && EMPTY_EXAM_TEXT.matcher(compact(stripTags(html))).find()) {
            out.valid = true;
            out.confirmedEmpty = true;
        }

        if (out.exams.length() > 0) out.confirmedEmpty = false;

        // 可见的下一页无法直接 GET 时，交给已有浏览器流程，不提交部分结果。
        Matcher am = Pattern.compile("<(?:a|button)\\b([^>]*)>(.*?)</(?:a|button)>", FLAGS).matcher(html);
        while (am.find()) {
            String label = compact(stripTags(am.group(2)));
            Map<String, String> attrs = parseAttrs(am.group(1));
            if (!isNextPage(label, attrs) && !compact(am.group(2)).matches("(?is).*<img[^>]*alt=['\"]?(?:下一页|下页|下一頁).*")) continue;
            if (attrs.containsKey("disabled") || attrs.getOrDefault("class", "").contains("disabled")
                    || "true".equalsIgnoreCase(attrs.get("aria-disabled"))) continue;
            String nextUrl = resolveAcademicUrl(pageUrl, attrs.get("href"));
            if (nextUrl.isEmpty() || !nextUrl.contains("/jsxsd/") || attrs.containsKey("onclick")) {
                out.requiresBrowser = true;
            } else {
                out.nextPageUrl = nextUrl;
            }
        }
        Matcher input = Pattern.compile("<input\\b([^>]*)>", FLAGS).matcher(html);
        while (input.find()) {
            Map<String, String> attrs = parseAttrs(input.group(1));
            if (isNextPage(attrs.getOrDefault("value", ""), attrs)
                    && !attrs.containsKey("disabled") && !"hidden".equalsIgnoreCase(attrs.get("type"))) {
                out.requiresBrowser = true;
            }
        }
        if (out.nextPageUrl.isEmpty()) {
            Matcher pages = Pattern.compile("(?:第(\\d+)页?[,，]?共(\\d+)|(\\d+)/(\\d+))页")
                    .matcher(compact(stripTags(html)));
            while (pages.find()) {
                int group = pages.group(1) != null ? 1 : 3;
                if (parsePositiveInt(pages.group(group)) < parsePositiveInt(pages.group(group + 1))) {
                    out.requiresBrowser = true;
                }
            }
        }
        return out;
    }

    private static boolean isNextPage(String label, Map<String, String> attrs) {
        return compact(label).matches("下一页|下页|下一頁")
                || compact(attrs.getOrDefault("title", "")).matches("下一页|下页|下一頁")
                || compact(attrs.getOrDefault("aria-label", "")).matches("下一页|下页|下一頁");
    }

    private static String readExamCell(List<RawCell> cells, Integer col) {
        if (col == null || col < 0 || col >= cells.size()) return "";
        RawCell c = cells.get(col);
        return c.colSpan == 1 ? clean(c.text) : "";
    }

    private static String cleanExamOptional(String raw) {
        String v = clean(raw);
        return EXAM_PLACEHOLDER.matcher(v).matches() ? "" : v;
    }

    private static String cleanExamTime(String raw) {
        String v = cleanExamOptional(raw);
        return v.isEmpty() ? "" : EXAM_CLOCK_DASH.matcher(v).replaceAll("$1$2$3");
    }

    private static String cleanExamInvigilator(String raw) {
        String v = cleanExamOptional(raw);
        if (v.isEmpty()) return "";
        return v.replaceAll("\\s*[,，;；]\\s*", ", ")
                .replaceAll("^,\\s*|,\\s*$", "")
                .trim();
    }

    // ========================== 4. 查空教室（ROOMS） ==========================

    public static final class RoomFormPlan {
        public boolean recognized;
        public boolean needsWebViewCascade;
        public boolean readyToPost;
        public String chooseMessage = "";
        public String postUrl = "";
        public final Map<String, String> postParams = new LinkedHashMap<>();
        public JSONObject roomConditions;
        public JSONArray fields = new JSONArray();
        public int week;
        public int day;
        public String period = "all";
        public String summary = "";
    }

    /**
     * 解析查空教室表单，构造直连 POST 参数或直接返回条件面板数据。
     * 当用户切换了非默认校区且表单需要执行前端 JS onchange 异步加载教学楼列表时，
     * 标记 {@code needsWebViewCascade = true} 由调用方无缝切回 WebView。
     */
    public static RoomFormPlan parseRoomForm(String html, String pageUrl, JSONObject request) {
        RoomFormPlan out = new RoomFormPlan();
        if (html == null || html.isEmpty() || pageUrl == null) return out;
        JSONObject wanted = request != null && request.optJSONObject("roomConditions") != null
                ? request.optJSONObject("roomConditions") : new JSONObject();
        String roomAction = request != null ? request.optString("roomAction", "") : "";

        Matcher fm = FORM.matcher(html);
        while (fm.find()) {
            Map<String, String> fAttrs = parseAttrs(fm.group(1));
            String fBody = fm.group(2);
            List<SelectField> selects = extractSelects(fBody);
            SelectField campus = null, building = null, week = null, weekEnd = null,
                    dayStart = null, dayEnd = null, periodStart = null, periodEnd = null;
            for (SelectField s : selects) {
                String k = s.key().toLowerCase(Locale.ROOT);
                String lbl = compact(s.label);
                if (campus == null && (lbl.contains("校区") || k.matches("^(?:xqid|xqbh|xqdm|campusid|campus)$"))) campus = s;
                else if (building == null && (lbl.contains("教学楼") || lbl.contains("楼栋") || lbl.contains("教学建筑")
                        || k.matches("^(?:jxlid|jxlbh|jxl|jzwid|buildingid|building)$"))) building = s;
                else if (weekEnd == null && (lbl.contains("结束周") || lbl.contains("截止周") || lbl.contains("终止周")
                        || k.matches("^(?:zc2|zcend|jszc)$"))) weekEnd = s;
                else if (week == null && (lbl.contains("周次") || lbl.contains("起始周") || lbl.contains("开始周") || lbl.contains("教学周")
                        || k.matches("^(?:zc|zc1|zcstar|zcstart|kszc|week|weekno)$"))) week = s;
                else if (dayEnd == null && (lbl.contains("结束星期") || lbl.contains("截止星期") || lbl.contains("终止星期")
                        || k.matches("^(?:xq2|xqend|jsxq)$"))) dayEnd = s;
                else if (dayStart == null && (lbl.contains("星期") || lbl.contains("起始星期") || lbl.contains("开始星期")
                        || k.matches("^(?:xq|xq1|xqstart|ksxq)$"))) dayStart = s;
                else if (periodEnd == null && (lbl.contains("结束节次") || lbl.contains("截止节次") || lbl.contains("终止节次")
                        || k.matches("^(?:jc2|jcend|jsjc)$"))) periodEnd = s;
                else if (periodStart == null && (lbl.contains("节次") || lbl.contains("起始节次") || lbl.contains("开始节次")
                        || k.matches("^(?:jc|jc1|jcstart|ksjc)$"))) periodStart = s;
            }
            if (campus == null || week == null) continue;

            String actionUrl = resolveAcademicUrl(pageUrl, fAttrs.get("action"));
            if (actionUrl.isEmpty() || !actionUrl.contains("/jsxsd/")) continue;
            out.recognized = true;
            out.postUrl = actionUrl;

            String roomInputName = findRoomTextInputName(fBody);
            List<OptionItem> campuses = namedChoices(campus);
            List<OptionItem> buildings = building != null ? namedChoices(building) : Collections.emptyList();
            List<OptionItem> weeks = weekChoices(week, weekEnd);
            List<OptionItem> days = dayChoices(dayStart, dayEnd);
            List<OptionItem> periods = periodStart != null ? namedChoices(periodStart) : Collections.emptyList();

            String selCampus = matchChoice(campuses, wanted.optString("campus"), wanted.optString("campusHint"));
            OptionItem defaultCampus = campus.selectedOption();
            String defaultCampusVal = defaultCampus != null ? defaultCampus.value : "";
            boolean switchedCampus = !selCampus.isEmpty() && !selCampus.equals(defaultCampusVal);

            String wantedBuilding = wanted.optString("building", "").trim();
            String selBuilding = matchChoice(buildings, wantedBuilding, wanted.optString("buildingHint"));
            // 若表单的教学楼下拉依赖前端 JS 联动加载（初始为空），但本次查询已携带上次记住的精确校区值与教学楼值，
            // 直接带参 HTTP POST 查空教室，免去隐藏 WebView 联动等待；若值失效导致结果无法识别，调用方会自动回退 WebView。
            boolean buildingFromSaved = "query".equals(roomAction)
                    && !selCampus.isEmpty()
                    && !wantedBuilding.isEmpty()
                    && selBuilding.isEmpty()
                    && buildings.isEmpty();
            if (buildingFromSaved) {
                selBuilding = wantedBuilding;
            }

            boolean needCascadeForOptions = !"query".equals(roomAction)
                    && building != null
                    && (switchedCampus || (!selCampus.isEmpty() && buildings.isEmpty() && campus.hasOnChange));
            boolean needCascadeForQuery = "query".equals(roomAction)
                    && building != null
                    && selBuilding.isEmpty()
                    && (switchedCampus || (!selCampus.isEmpty() && buildings.isEmpty() && campus.hasOnChange));
            if (needCascadeForOptions || needCascadeForQuery) {
                out.needsWebViewCascade = true;
                return out;
            }

            if (selBuilding.isEmpty() && wanted.optBoolean("fallbackFirstBuilding", false)
                    && wantedBuilding.isEmpty() && !buildings.isEmpty()) {
                selBuilding = buildings.get(0).value;
            }
            String selWeek = matchExactValue(weeks, wanted.optString("week"));
            String selDay = matchExactValue(days, wanted.optString("day"));
            String selPeriod = matchExactValue(periods, wanted.optString("period"));
            String roomFilter = wanted.optString("room", "").trim();
            String campusLabel = labelOfChoice(campuses, selCampus, wanted.optString("campusLabel"));
            String buildingLabel = labelOfChoice(buildings, selBuilding, wanted.optString("buildingLabel"));

            try {
                JSONObject cond = new JSONObject();
                cond.put("campuses", toJsonChoices(campuses));
                cond.put("buildings", toJsonChoices(buildings));
                cond.put("weeks", toJsonChoices(weeks));
                cond.put("days", toJsonChoices(days));
                cond.put("periods", toJsonChoices(periods));
                cond.put("campus", selCampus);
                cond.put("building", selBuilding);
                if (!campusLabel.isEmpty()) cond.put("campusLabel", campusLabel);
                if (!buildingLabel.isEmpty()) cond.put("buildingLabel", buildingLabel);
                cond.put("week", selWeek);
                cond.put("day", selDay);
                cond.put("period", selPeriod);
                cond.put("room", roomFilter);
                cond.put("hasRoomField", !roomInputName.isEmpty());
                out.roomConditions = cond;
            } catch (JSONException ignored) {}

            if (!"query".equals(roomAction) || selCampus.isEmpty() || selWeek.isEmpty()) {
                out.chooseMessage = "请选择校区、教学楼、周次和星期后查询。";
                return out;
            }
            if (wanted.optBoolean("requireBuilding", false) && building != null && selBuilding.isEmpty()) {
                out.chooseMessage = "请选择所在教学楼。";
                return out;
            }
            if (!wantedBuilding.isEmpty() && selBuilding.isEmpty()) {
                out.chooseMessage = "该教学楼不在当前校区的选项中，请重新选择或选全部教学楼。";
                return out;
            }

            collectFormDefaults(fBody, out.postParams);
            out.postParams.put(campus.key(), selCampus);
            OptionItem wkOpt = findWeekOption(week, selWeek);
            if (wkOpt == null) {
                out.chooseMessage = "学校的周次选项已变化，请重新选择。";
                return out;
            }
            out.postParams.put(week.key(), wkOpt.value);
            if (weekEnd != null) {
                OptionItem wkEndOpt = findWeekOption(weekEnd, selWeek);
                if (wkEndOpt != null) out.postParams.put(weekEnd.key(), wkEndOpt.value);
            }
            if (building != null && !building.disabled) {
                out.postParams.put(building.key(), !selBuilding.isEmpty() ? selBuilding : emptyOptionValue(building));
            }
            if (!selDay.isEmpty() && dayStart != null && !dayStart.disabled) {
                OptionItem dOpt = findDayOption(dayStart, selDay);
                if (dOpt != null) out.postParams.put(dayStart.key(), dOpt.value);
                if (dayEnd != null && !dayEnd.disabled) {
                    OptionItem dEndOpt = findDayOption(dayEnd, selDay);
                    if (dEndOpt != null) out.postParams.put(dayEnd.key(), dEndOpt.value);
                }
            }
            if (periodStart != null && !periodStart.disabled && wanted.has("period")) {
                String pVal = !selPeriod.isEmpty() ? selPeriod : emptyOptionValue(periodStart);
                if (!selPeriod.isEmpty() || hasOptionValue(periodStart, pVal)) {
                    out.postParams.put(periodStart.key(), pVal);
                }
                if (periodEnd != null && !periodEnd.disabled) {
                    String peVal = !selPeriod.isEmpty() && hasOptionValue(periodEnd, selPeriod)
                            ? selPeriod : emptyOptionValue(periodEnd);
                    if (!selPeriod.isEmpty() || hasOptionValue(periodEnd, peVal)) {
                        out.postParams.put(periodEnd.key(), peVal);
                    }
                }
            }
            if (!roomInputName.isEmpty() && wanted.has("room")) {
                out.postParams.put(roomInputName, roomFilter);
            }

            out.week = parsePositiveInt(selWeek);
            out.day = parsePositiveInt(selDay);
            out.period = "all";
            out.summary = buildRoomSummary(campusLabel, buildingLabel, out.week, out.day);
            out.readyToPost = true;
            return out;
        }
        return out;
    }

    /** 解析查空教室结果页 HTML，输出与 sdjtu-rooms.js 兼容的完整结果 JSONObject；无法识别返回 null。 */
    public static JSONObject parseRoomResult(String html, RoomFormPlan plan) {
        if (html == null || html.isEmpty() || plan == null) return null;

        List<String> tables = extractInnermostTables(html);
        Map<String, String> byRoom = new LinkedHashMap<>();
        Map<String, Map<String, String>> byRoomPeriods = new LinkedHashMap<>();
        Set<Integer> dayChoicesSet = new LinkedHashSet<>();
        Set<String> periodChoicesSet = new LinkedHashSet<>();
        boolean matchedTable = false;

        // Pass 1：先扫描全部表格并汇总全部可用星期，防止表格排列顺序导致提前改写用户查询日期
        final class ParsedRoomTable {
            final List<List<RawCell>> rows;
            final RoomTableShape shape;
            ParsedRoomTable(List<List<RawCell>> rows, RoomTableShape shape) {
                this.rows = rows;
                this.shape = shape;
            }
        }
        List<ParsedRoomTable> parsedTables = new ArrayList<>();
        boolean hasGridTable = false;
        for (String tbl : tables) {
            List<List<RawCell>> rows = parseTableRows(tbl);
            RoomTableShape shape = detectRoomShape(rows, tbl);
            if (shape == null) continue;
            matchedTable = true;
            parsedTables.add(new ParsedRoomTable(rows, shape));
            if (shape.statusCol < 0) {
                hasGridTable = true;
                for (RoomSlot slot : shape.slots) dayChoicesSet.add(slot.day);
            }
        }

        // 严格尊重用户原始查询星期：若表格集合中不存在目标星期，绝不擅自回退为其他星期的空闲状态
        int resolvedDay = plan.day;
        if (hasGridTable) {
            if (plan.day > 0) {
                if (!dayChoicesSet.contains(plan.day)) {
                    return null;
                }
                resolvedDay = plan.day;
            } else {
                resolvedDay = dayChoicesSet.isEmpty() ? 0 : dayChoicesSet.iterator().next();
            }
        }

        // Pass 2：按已确定的 resolvedDay 统一提取所有表格数据
        for (ParsedRoomTable pt : parsedTables) {
            List<List<RawCell>> rows = pt.rows;
            RoomTableShape shape = pt.shape;

            if (shape.statusCol >= 0) {
                for (int r = shape.startRow; r < rows.size(); r++) {
                    List<RawCell> cells = rows.get(r);
                    if (shape.nameCol >= cells.size() || shape.statusCol >= cells.size()) continue;
                    RawCell rc = cells.get(shape.nameCol);
                    if (rc.colSpan != 1 || rc.rowSpan != 1) continue;
                    String name = buildRoomRowName(cells, shape);
                    if (name.isEmpty()) continue;
                    String val = compact(cells.get(shape.statusCol).text);
                    String st = ROOM_FREE_WORD.matcher(val).matches() ? "free"
                            : ROOM_BUSY_WORD.matcher(val).matches() ? "busy" : "unknown";
                    byRoom.put(name, byRoom.containsKey(name) ? combineStates(byRoom.get(name), st) : st);
                }
            } else {
                List<RoomSlot> daySlots = new ArrayList<>();
                Map<String, List<Integer>> colsByPeriod = new LinkedHashMap<>();
                for (RoomSlot slot : shape.slots) {
                    if (slot.day != resolvedDay) continue;
                    daySlots.add(slot);
                    periodChoicesSet.add(slot.period);
                    colsByPeriod.computeIfAbsent(slot.period, k -> new ArrayList<>()).add(slot.col);
                }
                if (daySlots.isEmpty()) continue;
                for (int r = shape.startRow; r < rows.size(); r++) {
                    List<RawCell> cells = rows.get(r);
                    if (shape.nameCol >= cells.size()) continue;
                    RawCell rc = cells.get(shape.nameCol);
                    if (rc.colSpan != 1 || rc.rowSpan != 1) continue;
                    String name = buildRoomRowName(cells, shape);
                    if (name.isEmpty()) continue;

                    List<String> allStates = new ArrayList<>();
                    for (RoomSlot slot : daySlots) {
                        String st = isAligned(cells, shape.width, slot.col)
                                ? evalGridCellState(cells.get(slot.col), plan.week) : "unknown";
                        allStates.add(st);
                    }
                    String combined = combineStateList(allStates);
                    byRoom.put(name, byRoom.containsKey(name) ? combineStates(byRoom.get(name), combined) : combined);

                    Map<String, String> pMap = byRoomPeriods.computeIfAbsent(name, k -> new LinkedHashMap<>());
                    for (Map.Entry<String, List<Integer>> pe : colsByPeriod.entrySet()) {
                        List<String> ps = new ArrayList<>();
                        for (int col : pe.getValue()) {
                            ps.add(isAligned(cells, shape.width, col)
                                    ? evalGridCellState(cells.get(col), plan.week) : "unknown");
                        }
                        String pst = combineStateList(ps);
                        pMap.put(pe.getKey(), pMap.containsKey(pe.getKey())
                                ? combineStates(pMap.get(pe.getKey()), pst) : pst);
                    }
                }
            }
        }

        boolean confirmedEmpty = EMPTY_ROOM_TEXT.matcher(compact(stripTags(html))).find();
        if (!matchedTable && !confirmedEmpty) return null;
        if (byRoom.isEmpty() && !confirmedEmpty) return null;

        try {
            JSONArray roomsArr = new JSONArray();
            for (Map.Entry<String, String> e : byRoom.entrySet()) {
                JSONObject item = new JSONObject()
                        .put("name", e.getKey())
                        .put("state", e.getValue());
                Map<String, String> pMap = byRoomPeriods.get(e.getKey());
                if (pMap != null && !pMap.isEmpty()) {
                    JSONArray pArr = new JSONArray();
                    for (Map.Entry<String, String> pe : pMap.entrySet()) {
                        pArr.put(new JSONObject().put("period", pe.getKey()).put("state", pe.getValue()));
                    }
                    item.put("periods", pArr);
                }
                roomsArr.put(item);
            }
            JSONArray weeksArr = new JSONArray();
            if (plan.week > 0) weeksArr.put(plan.week);
            List<Integer> sortedDays = new ArrayList<>(dayChoicesSet);
            Collections.sort(sortedDays);
            JSONArray daysArr = new JSONArray();
            for (int d : sortedDays) daysArr.put(d);
            JSONArray periodsArr = new JSONArray();
            for (String p : periodChoicesSet) periodsArr.put(p);

            JSONObject choices = new JSONObject()
                    .put("weeks", weeksArr)
                    .put("days", daysArr)
                    .put("periods", periodsArr);
            JSONObject query = new JSONObject()
                    .put("week", plan.week)
                    .put("day", resolvedDay)
                    .put("period", "all");
            return new JSONObject()
                    .put("rooms", roomsArr)
                    .put("fields", plan.fields)
                    .put("choices", choices)
                    .put("query", query)
                    .put("roomConditions", plan.roomConditions != null ? plan.roomConditions : new JSONObject())
                    .put("summary", plan.summary);
        } catch (JSONException e) {
            return null;
        }
    }

    private static final class RoomSlot {
        final int day;
        final String period;
        final int col;
        RoomSlot(int day, String period, int col) {
            this.day = day;
            this.period = period;
            this.col = col;
        }
    }

    private static final class RoomTableShape {
        int startRow;
        int width;
        int nameCol;
        int statusCol = -1;
        final List<Integer> locationCols = new ArrayList<>();
        final List<RoomSlot> slots = new ArrayList<>();
    }

    private static RoomTableShape detectRoomShape(List<List<RawCell>> rows, String tableHtml) {
        int limit = Math.min(6, rows.size());
        for (int r = 0; r < limit; r++) {
            List<RawCell> cells = rows.get(r);
            List<String> labels = new ArrayList<>();
            for (RawCell c : cells) labels.add(compact(c.text));

            int nameCol = -1, statusCol = -1;
            for (int i = 0; i < labels.size(); i++) {
                if (nameCol < 0 && ROOM_NAME_HEADER.matcher(labels.get(i)).matches()) nameCol = i;
                if (statusCol < 0 && ROOM_STATUS_HEADER.matcher(labels.get(i)).matches()) statusCol = i;
            }
            if (nameCol >= 0 && statusCol >= 0 && allColSpanOne(cells)) {
                RoomTableShape s = new RoomTableShape();
                s.startRow = r + 1;
                s.nameCol = nameCol;
                s.statusCol = statusCol;
                for (int i = 0; i < labels.size(); i++) {
                    if (labels.get(i).matches("^(?:校区|所在教学楼|教学楼|楼栋|功能区)$")) s.locationCols.add(i);
                }
                return s;
            }
            if (nameCol < 0) {
                boolean knownGrid = (tableHtml.toLowerCase(Locale.ROOT).contains("id=\"kbtable\"")
                        || tableHtml.toLowerCase(Locale.ROOT).contains("id='kbtable'")
                        || tableHtml.toLowerCase(Locale.ROOT).contains("id=\"datalist\"")
                        || tableHtml.toLowerCase(Locale.ROOT).contains("id='datalist'"))
                        && !labels.isEmpty()
                        && labels.get(0).matches("^(?:|星期|星期[/／]教室|教室[/／]星期)$");
                if (!knownGrid) continue;
                nameCol = 0;
            }
            if (cells.size() < 2) continue;
            boolean prefixOk = true;
            int offset = 0;
            for (int i = 0; i <= nameCol; i++) {
                if (cells.get(i).colSpan != 1) { prefixOk = false; break; }
                if (cells.get(i).rowSpan > 1) offset++;
            }
            if (!prefixOk) continue;

            List<RawCell> sub = r + 1 < rows.size() ? rows.get(r + 1) : Collections.emptyList();
            List<RawCell> leafHeaders = sub.size() > (nameCol + 1 - offset)
                    ? sub.subList(Math.max(0, nameCol + 1 - offset), sub.size())
                    : Collections.emptyList();
            boolean hasPeriods = !leafHeaders.isEmpty();
            for (RawCell lc : leafHeaders) {
                if (periodText(lc.tdValue.isEmpty() ? lc.text : lc.tdValue).isEmpty()) {
                    hasPeriods = false;
                    break;
                }
            }
            int column = 0;
            List<RoomSlot> slots = new ArrayList<>();
            for (RawCell header : cells) {
                Matcher dm = DAY_HEADER_SLOT.matcher(compact(header.text));
                int day = dm.matches() ? dayNumber(dm.group(1)) : 0;
                String inlinePeriod = dm.matches() && dm.group(2) != null ? periodText(dm.group(2)) : "";
                int cs = Math.max(1, header.colSpan);
                for (int i = 0; i < cs; i++, column++) {
                    if (day <= 0) continue;
                    String period;
                    int leafIdx = column - offset;
                    if (hasPeriods && leafIdx >= 0 && leafIdx < sub.size() && sub.get(leafIdx).colSpan == 1) {
                        RawCell lf = sub.get(leafIdx);
                        period = periodText(lf.tdValue.isEmpty() ? lf.text : lf.tdValue);
                    } else {
                        period = !inlinePeriod.isEmpty() ? inlinePeriod : "教务查询所选节次";
                    }
                    if (!period.isEmpty()) slots.add(new RoomSlot(day, period, column));
                }
            }
            if (!slots.isEmpty() && (!hasPeriods || sub.size() + offset == column)) {
                RoomTableShape s = new RoomTableShape();
                s.startRow = r + (hasPeriods ? 2 : 1);
                s.width = column;
                s.nameCol = nameCol;
                for (int i = 0; i < labels.size(); i++) {
                    if (labels.get(i).matches("^(?:校区|教学楼|所在教学楼|楼栋)$")) s.locationCols.add(i);
                }
                s.slots.addAll(slots);
                return s;
            }
        }
        return null;
    }

    private static String buildRoomRowName(List<RawCell> cells, RoomTableShape shape) {
        String base = clean(cells.get(shape.nameCol).text);
        if (base.isEmpty() || base.length() > 100
                || compact(base).matches("^(?:暂无|无记录|未查询到|合计|小计|共\\d+条).*")) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int locCol : shape.locationCols) {
            if (locCol >= 0 && locCol < cells.size()) {
                String loc = clean(cells.get(locCol).text);
                if (!loc.isEmpty()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(loc);
                }
            }
        }
        if (sb.length() > 0) sb.append(" · ");
        sb.append(base);
        return sb.toString();
    }

    private static boolean isAligned(List<RawCell> cells, int width, int col) {
        if (width > 0 && cells.size() != width) return false;
        if (col < 0 || col >= cells.size()) return false;
        for (int i = 0; i <= col; i++) {
            if (cells.get(i).colSpan != 1 || cells.get(i).rowSpan != 1) return false;
        }
        return true;
    }

    private static String evalGridCellState(RawCell cell, int week) {
        if (cell.colSpan != 1 || cell.rowSpan != 1) return "unknown";
        String rawInner = cell.rawInner;
        String[] parts = rawInner.split("(?i)<(?:br|hr|/?div|/?p|/?li)\\b[^>]*>");
        List<String> lines = new ArrayList<>();
        for (String p : parts) {
            String t = clean(stripTags(p));
            if (!t.isEmpty()) lines.add(t);
        }
        if (lines.isEmpty()) {
            // 同时检查外层 td 与全部嵌套元素（如 span/div/i）的 title、aria-label、class、style/background
            String combinedRaw = cell.rawAttrs + " " + rawInner;
            String combinedLower = combinedRaw.toLowerCase(Locale.ROOT);
            Matcher labelM = Pattern.compile("(?is)\\b(?:title|aria-label)\\s*=\\s*([\"'])(.*?)\\1").matcher(combinedRaw);
            boolean freeLabel = false;
            boolean busyLabel = combinedLower.matches("(?s).*\\bclass\\s*=\\s*[\"'][^\"']*\\b(?:busy|occupied|booked|used|full|red)\\b.*");
            while (labelM.find()) {
                String lbl = compact(decodeEntities(labelM.group(2)));
                if (lbl.isEmpty()) continue;
                if (ROOM_FREE_WORD.matcher(lbl).matches()) freeLabel = true;
                else if (ROOM_BUSY_WORD.matcher(lbl).matches() || lbl.contains("占用") || lbl.contains("有课")
                        || lbl.contains("借用") || lbl.contains("考试") || lbl.contains("停用")
                        || lbl.contains("不可用")) busyLabel = true;
                else return "unknown";
            }
            if (busyLabel) return freeLabel ? "unknown" : "busy";
            if (combinedLower.contains("bgcolor") || combinedLower.contains("background")
                    || combinedLower.matches("(?s).*\\bclass\\s*=\\s*[\"'][^\"']*(?:busy|occupied|booked|disabled|used).*")
                    || rawInner.toLowerCase(Locale.ROOT).matches("(?s).*<(?:img|a|svg|button|input|iframe|canvas|i)\\b.*")) {
                return "unknown";
            }
            return "free";
        }
        List<String> states = new ArrayList<>();
        for (String line : lines) {
            String c = compact(line);
            if (ROOM_FREE_WORD.matcher(c).matches()) states.add("free");
            else if (ROOM_BUSY_WORD.matcher(c).matches()) states.add("busy");
            else states.add(bookingState(line, week));
        }
        return combineStateList(states);
    }

    private static String bookingState(String text, int week) {
        String s = compact(text)
                .replace('（', '(').replace('）', ')')
                .replaceAll("[,，、]", ",")
                .replaceAll("[～~至—–]", "-");
        if (s.matches(".*(?:加载中|待定|状态未知|另行通知|数据异常).*")) return "unknown";
        if (week <= 0) return "busy";

        Matcher m = ROOM_WEEK_RANGES.matcher(s);
        boolean found = false, active = false, invalid = false;
        StringBuffer rest = new StringBuffer();
        while (m.find()) {
            if (m.start() > 0 && "0123456789,-".indexOf(s.charAt(m.start() - 1)) >= 0) invalid = true;
            found = true;
            String parity = m.group(2) != null ? m.group(2)
                    : (m.group(3) != null ? m.group(3) : (m.group(4) != null ? m.group(4) : ""));
            for (String part : m.group(1).split(",")) {
                String[] bounds = part.split("-");
                int a = parsePositiveInt(bounds[0]);
                int b = parsePositiveInt(bounds[bounds.length - 1]);
                if (a < 1 || b < a || b > 60) { invalid = true; continue; }
                if (a <= week && week <= b) {
                    if (parity.isEmpty() || a == b || (week % 2 == ("单".equals(parity) ? 1 : 0))) {
                        active = true;
                    }
                }
            }
            m.appendReplacement(rest, "");
        }
        m.appendTail(rest);
        if (!found || invalid || rest.toString().matches(".*(?:周|待定|另有|另行).*")) return "unknown";
        return active ? "busy" : "free";
    }

    private static String combineStates(String a, String b) {
        if ("busy".equals(a) || "busy".equals(b)) return "busy";
        if ("unknown".equals(a) || "unknown".equals(b)) return "unknown";
        return "free";
    }

    private static String combineStateList(List<String> states) {
        if (states.isEmpty()) return "unknown";
        if (states.contains("busy")) return "busy";
        return states.contains("unknown") ? "unknown" : "free";
    }

    // ========================== HTML / 表单基础解析 ==========================

    private static final class RawCell {
        final String tag;
        final String rawAttrs;
        final String rawInner;
        final String text;
        final String tdValue;
        final int colSpan;
        final int rowSpan;

        RawCell(String tag, String rawAttrs, String rawInner, String text, String tdValue, int colSpan, int rowSpan) {
            this.tag = tag;
            this.rawAttrs = rawAttrs;
            this.rawInner = rawInner;
            this.text = text;
            this.tdValue = tdValue;
            this.colSpan = colSpan;
            this.rowSpan = rowSpan;
        }
    }

    private static final class SpanCell {
        final RawCell cell;
        final int until;
        SpanCell(RawCell cell, int until) {
            this.cell = cell;
            this.until = until;
        }
    }

    private static List<String> extractInnermostTables(String html) {
        List<String> out = new ArrayList<>();
        List<Integer> stack = new ArrayList<>();
        Pattern tok = Pattern.compile("(?i)<table\\b|</table>");
        Matcher m = tok.matcher(html);
        List<int[]> ranges = new ArrayList<>();
        while (m.find()) {
            if (m.group().toLowerCase(Locale.ROOT).startsWith("<table")) {
                stack.add(m.start());
            } else if (!stack.isEmpty()) {
                int start = stack.remove(stack.size() - 1);
                ranges.add(new int[]{start, m.end()});
            }
        }
        for (int i = 0; i < ranges.size(); i++) {
            int[] cur = ranges.get(i);
            boolean hasChild = false;
            for (int j = 0; j < ranges.size(); j++) {
                if (i == j) continue;
                int[] other = ranges.get(j);
                if (other[0] > cur[0] && other[1] < cur[1]) {
                    hasChild = true;
                    break;
                }
            }
            if (!hasChild) out.add(html.substring(cur[0], cur[1]));
        }
        if (out.isEmpty()) {
            Matcher tm = TABLE.matcher(html);
            while (tm.find()) out.add(tm.group(0));
        }
        return out;
    }

    private static List<List<RawCell>> parseTableRows(String tableHtml) {
        List<List<RawCell>> rows = new ArrayList<>();
        Matcher rm = TR.matcher(tableHtml);
        while (rm.find()) {
            List<RawCell> cells = new ArrayList<>();
            Matcher cm = CELL.matcher(rm.group(1));
            while (cm.find()) {
                String tag = cm.group(1).toLowerCase(Locale.ROOT);
                String attrsRaw = cm.group(2);
                String inner = cm.group(3);
                Map<String, String> attrs = parseAttrs(attrsRaw);
                int cs = Math.max(1, parseIntDefault(attrs.get("colspan"), 1));
                int rs = parseIntDefault(attrs.get("rowspan"), 1);
                String tdVal = attrs.getOrDefault("tdvalue", "");
                cells.add(new RawCell(tag, attrsRaw, inner, clean(stripTags(inner)), tdVal, cs, rs));
            }
            if (!cells.isEmpty()) rows.add(cells);
        }
        return rows;
    }

    private static List<SelectField> extractSelects(String formBody) {
        List<SelectField> out = new ArrayList<>();
        Matcher sm = SELECT.matcher(formBody);
        while (sm.find()) {
            Map<String, String> attrs = parseAttrs(sm.group(1));
            String name = attrs.getOrDefault("name", "").trim();
            String id = attrs.getOrDefault("id", "").trim();
            boolean disabled = attrs.containsKey("disabled");
            boolean hasOnChange = attrs.containsKey("onchange");
            String label = attrs.getOrDefault("aria-label", attrs.getOrDefault("title", ""));
            if (label.isEmpty()) {
                int beforeStart = Math.max(0, sm.start() - 120);
                String before = stripTags(formBody.substring(beforeStart, sm.start()));
                int lastSep = Math.max(before.lastIndexOf('\n'), Math.max(before.lastIndexOf('；'), before.lastIndexOf('>')));
                label = clean(lastSep >= 0 ? before.substring(lastSep + 1) : before);
                if (label.length() > 16) label = label.substring(label.length() - 16);
            }
            List<OptionItem> opts = new ArrayList<>();
            Matcher om = OPTION.matcher(sm.group(2));
            while (om.find()) {
                Map<String, String> oa = parseAttrs(om.group(1));
                String text = clean(stripTags(om.group(2)));
                String val = oa.containsKey("value") ? decodeEntities(oa.get("value")) : text;
                opts.add(new OptionItem(val, text, oa.containsKey("selected"), oa.containsKey("disabled")));
            }
            out.add(new SelectField(name, id, label, disabled, hasOnChange, opts));
        }
        return out;
    }

    private static void collectFormDefaults(String formBody, Map<String, String> params) {
        Matcher im = INPUT.matcher(formBody);
        while (im.find()) {
            Map<String, String> a = parseAttrs(im.group(1));
            if (a.containsKey("disabled")) continue;
            String name = a.getOrDefault("name", "").trim();
            if (name.isEmpty()) continue;
            String type = a.getOrDefault("type", "text").trim().toLowerCase(Locale.ROOT);
            if ("submit".equals(type) || "button".equals(type) || "reset".equals(type)
                    || "image".equals(type) || "file".equals(type)) continue;
            if (("checkbox".equals(type) || "radio".equals(type)) && !a.containsKey("checked")) continue;
            params.put(name, decodeEntities(a.getOrDefault("value", "")));
        }
        for (SelectField s : extractSelects(formBody)) {
            if (s.disabled || s.key().isEmpty()) continue;
            OptionItem sel = s.selectedOption();
            params.put(s.key(), sel != null ? sel.value : "");
        }
    }

    private static String findRoomTextInputName(String formBody) {
        Matcher im = INPUT.matcher(formBody);
        while (im.find()) {
            Map<String, String> a = parseAttrs(im.group(1));
            String type = a.getOrDefault("type", "text").trim().toLowerCase(Locale.ROOT);
            if (!type.matches("text|number|search")) continue;
            String name = a.getOrDefault("name", a.getOrDefault("id", "")).trim();
            if (name.toLowerCase(Locale.ROOT).matches("^(?:jsmc|jsbh|room|classroom)$")) return name;
        }
        return "";
    }

    private static boolean hasAnyTermOption(SelectField s) {
        for (OptionItem o : s.options) if (!normalizeTerm(o.label).isEmpty()) return true;
        return false;
    }

    private static boolean hasExactOption(SelectField s, String target) {
        for (OptionItem o : s.options) if (!o.disabled && target.equals(compact(o.label))) return true;
        return false;
    }

    private static boolean hasOptionValue(SelectField s, String val) {
        for (OptionItem o : s.options) if (!o.disabled && val.equals(o.value)) return true;
        return false;
    }

    private static boolean isPlaceholder(OptionItem o) {
        String v = o.value.trim();
        String lbl = compact(o.label).replaceAll("[-－—*＊()（）]", "");
        return v.isEmpty() || v.matches("(?i)^(?:all|null|undefined|-1)$")
                || lbl.isEmpty()
                || lbl.matches(".*(?:请选择|选择校区|选择教学楼|选择周次|不限|全部|所有|加载中|^任意|^无$).*");
    }

    private static String emptyOptionValue(SelectField s) {
        for (OptionItem o : s.options) if (!o.disabled && o.value.isEmpty()) return "";
        for (OptionItem o : s.options) if (!o.disabled && isPlaceholder(o)) return o.value;
        return "";
    }

    private static List<OptionItem> namedChoices(SelectField s) {
        List<OptionItem> out = new ArrayList<>();
        if (s == null || s.disabled) return out;
        for (OptionItem o : s.options) {
            if (!o.disabled && !isPlaceholder(o)) out.add(o);
        }
        return out;
    }

    private static List<OptionItem> weekChoices(SelectField week, SelectField weekEnd) {
        List<OptionItem> out = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        for (OptionItem o : week.options) {
            if (o.disabled) continue;
            int n = optionWeek(o);
            if (n > 0 && (weekEnd == null || findWeekOption(weekEnd, String.valueOf(n)) != null) && seen.add(n)) {
                out.add(new OptionItem(String.valueOf(n), o.label, o.selected, false));
            }
        }
        return out;
    }

    private static List<OptionItem> dayChoices(SelectField dayStart, SelectField dayEnd) {
        List<OptionItem> out = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        if (dayStart != null && !dayStart.disabled) {
            for (OptionItem o : dayStart.options) {
                if (o.disabled) continue;
                int d = optionDay(o);
                if (d >= 1 && d <= 7 && (dayEnd == null || findDayOption(dayEnd, String.valueOf(d)) != null) && seen.add(d)) {
                    out.add(new OptionItem(String.valueOf(d), DAYS[d], o.selected, false));
                }
            }
        }
        if (out.isEmpty()) {
            for (int d = 1; d <= 7; d++) out.add(new OptionItem(String.valueOf(d), DAYS[d], false, false));
        }
        return out;
    }

    private static OptionItem findWeekOption(SelectField s, String weekNumStr) {
        int target = parsePositiveInt(weekNumStr);
        if (target <= 0) return null;
        for (OptionItem o : s.options) {
            if (!o.disabled && optionWeek(o) == target) return o;
        }
        return null;
    }

    private static OptionItem findDayOption(SelectField s, String dayNumStr) {
        int target = parsePositiveInt(dayNumStr);
        if (target < 1 || target > 7) return null;
        for (OptionItem o : s.options) {
            if (!o.disabled && optionDay(o) == target) return o;
        }
        return null;
    }

    private static int optionWeek(OptionItem o) {
        if (o == null || isPlaceholder(o)) return 0;
        String t = compact(o.label);
        Matcher m = Pattern.compile("^(?:第)?(\\d{1,2})(?:周(?:[（(].*)?)?$").matcher(t);
        if (m.matches()) {
            int n = parsePositiveInt(m.group(1));
            return n <= 60 ? n : 0;
        }
        if (o.value.trim().matches("^\\d{1,2}$")) {
            int n = parsePositiveInt(o.value.trim());
            return n <= 60 ? n : 0;
        }
        Matcher cn = Pattern.compile("^第?([一二三四五六七八九十]{1,3})周(?:[（(].*)?$").matcher(t);
        if (cn.matches()) {
            int n = parseChineseNumber(cn.group(1));
            return n > 0 && n <= 60 ? n : 0;
        }
        return 0;
    }

    private static int parseChineseNumber(String s) {
        String digits = "零一二三四五六七八九";
        int ten = s.indexOf('十');
        if (ten < 0) return digits.indexOf(s.charAt(0));
        int high = ten == 0 ? 1 : digits.indexOf(s.charAt(0));
        int low = ten == s.length() - 1 ? 0 : digits.indexOf(s.charAt(ten + 1));
        return high >= 0 && low >= 0 ? high * 10 + low : 0;
    }

    private static int optionDay(OptionItem o) {
        if (o == null || isPlaceholder(o)) return 0;
        int d = dayNumber(o.label);
        if (d >= 1 && d <= 7) return d;
        return o.value.trim().matches("^[1-7]$") ? parsePositiveInt(o.value.trim()) : 0;
    }

    private static int dayNumber(String s) {
        Matcher m = Pattern.compile("^(?:星期|周|礼拜)([一二三四五六日天1-7])$").matcher(compact(s));
        if (!m.matches()) return 0;
        String ch = m.group(1).replace('天', '日');
        int idx = "一二三四五六日".indexOf(ch);
        return idx >= 0 ? idx + 1 : parsePositiveInt(ch);
    }

    private static String periodText(String text) {
        String raw = compact(text).replaceAll("^第|(?:小节|节次|节)$", "").replaceAll("[－—–～]", "-");
        List<Integer> nums = new ArrayList<>();
        if (raw.matches("^(?:\\d\\d){2,8}$")) {
            for (int i = 0; i < raw.length(); i += 2) nums.add(Integer.parseInt(raw.substring(i, i + 2)));
        } else if (raw.matches("^\\d{1,2}(?:[-~至、,，]\\d{1,2})*$")) {
            Matcher m = Pattern.compile("\\d+").matcher(raw);
            while (m.find()) nums.add(Integer.parseInt(m.group()));
        } else {
            return "";
        }
        if (nums.isEmpty()) return "";
        for (int i = 0; i < nums.size(); i++) {
            int n = nums.get(i);
            if (n < 1 || n > 40 || (i > 0 && n <= nums.get(i - 1))) return "";
        }
        String sep = raw.matches(".*[-~至].*") ? "–" : "、";
        StringBuilder sb = new StringBuilder("第");
        for (int i = 0; i < nums.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(nums.get(i));
        }
        return sb.append('节').toString();
    }

    private static String matchChoice(List<OptionItem> list, String value, String hint) {
        String exactVal = matchExactValue(list, value);
        if (!exactVal.isEmpty()) return exactVal;
        String needle = compact(hint);
        if (needle.isEmpty()) return "";
        for (OptionItem o : list) if (compact(o.label).equals(needle)) return o.value;
        for (OptionItem o : list) if (compact(o.label).contains(needle)) return o.value;
        return "";
    }

    private static String matchExactValue(List<OptionItem> list, String value) {
        if (value == null || value.isEmpty()) return "";
        for (OptionItem o : list) if (value.equals(o.value)) return o.value;
        return "";
    }

    private static JSONArray toJsonChoices(List<OptionItem> list) throws JSONException {
        JSONArray arr = new JSONArray();
        for (OptionItem o : list) {
            arr.put(new JSONObject().put("value", o.value).put("label", o.label));
        }
        return arr;
    }

    private static String labelOfChoice(List<OptionItem> list, String value, String fallbackLabel) {
        if (value != null && !value.isEmpty()) {
            for (OptionItem o : list) if (value.equals(o.value)) return o.label;
        }
        return fallbackLabel == null ? "" : fallbackLabel.trim();
    }

    private static String buildRoomSummary(String campusLabel, String buildingLabel, int week, int day) {
        List<String> parts = new ArrayList<>();
        if (campusLabel != null && !campusLabel.isEmpty()) parts.add("校区 " + campusLabel);
        if (buildingLabel != null && !buildingLabel.isEmpty()) parts.add("所在教学楼 " + buildingLabel);
        if (week > 0) parts.add("第" + week + "周");
        if (day >= 1 && day <= 7) parts.add(DAYS[day]);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static boolean allColSpanOne(List<RawCell> cells) {
        for (RawCell c : cells) if (c.colSpan != 1) return false;
        return true;
    }

    private static String normalizeTerm(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = TERM_TEXT.matcher(compact(text));
        if (!m.find()) return "";
        String t = m.group(3);
        if ("一".equals(t)) t = "1";
        else if ("二".equals(t)) t = "2";
        else if ("三".equals(t)) t = "3";
        return m.group(1) + "-" + m.group(2) + "-" + t;
    }

    private static void putIfNonEmpty(JSONObject obj, String key, String val) throws JSONException {
        if (val != null && !val.isEmpty()) obj.put(key, val);
    }

    private static Map<String, String> parseAttrs(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        Matcher m = ATTR.matcher(raw);
        while (m.find()) {
            String k = m.group(1);
            if (k == null) continue;
            String v = m.group(2) != null ? m.group(2)
                    : (m.group(3) != null ? m.group(3)
                    : (m.group(4) != null ? m.group(4) : ""));
            map.put(k.toLowerCase(Locale.ROOT), v);
        }
        return map;
    }

    private static String stripTags(String html) {
        if (html == null || html.isEmpty()) return "";
        return decodeEntities(TAG_STRIP.matcher(html).replaceAll(" "));
    }

    private static String decodeEntities(String s) {
        if (s == null || s.isEmpty() || s.indexOf('&') < 0) return s == null ? "" : s;
        return s.replace("&nbsp;", " ")
                .replace("&#160;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String compact(String s) {
        return clean(s).replace(" ", "");
    }

    private static int parsePositiveInt(String s) {
        if (s == null) return 0;
        try {
            int n = Integer.parseInt(s.trim());
            return Math.max(0, n);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int parseIntDefault(String s, int def) {
        if (s == null || s.trim().isEmpty()) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}
