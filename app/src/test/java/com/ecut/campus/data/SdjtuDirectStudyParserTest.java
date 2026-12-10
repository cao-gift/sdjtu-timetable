package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 验证纯 HTTP 直连解析器对真实强智教务 fixture（培养方案、考试安排、查空教室）的解析与边界回退。
 */
public class SdjtuDirectStudyParserTest {

    private static final String BASE = SdjtuPortal.academicBase(SdjtuPortal.STUDENT_HOME);

    private static String fixture(String name) throws Exception {
        try (InputStream in = SdjtuDirectStudyParserTest.class
                .getResourceAsStream("/fixtures/qiangzhi/" + name)) {
            assertNotNull("missing fixture: " + name, in);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Test
    public void parsesPlanFixtureWithRowspanAndSkipsSubtotal() throws Exception {
        String html = fixture("sdjtu-plan.html");
        SdjtuDirectStudyParser.PlanPage page = SdjtuDirectStudyParser.parsePlanPage(
                html, BASE + "pyfa/topyfamx", "");
        assertTrue(page.hasData());
        JSONArray courses = page.data.getJSONArray("courses");
        assertEquals(3, courses.length());
        assertEquals("大学英语", courses.getJSONObject(0).getString("name"));
        assertEquals("DEMO01", courses.getJSONObject(0).getString("code"));
        assertEquals("2", courses.getJSONObject(0).getString("credit"));
        assertTrue(courses.getJSONObject(0).getString("system").contains("公共必修课"));
        // 第二行通过 rowspan 继承课程体系
        assertEquals("高等数学", courses.getJSONObject(1).getString("name"));
        assertTrue(courses.getJSONObject(1).getString("system").contains("公共必修课"));
        assertEquals("数据分析", courses.getJSONObject(2).getString("name"));
        assertEquals("专业选修课", courses.getJSONObject(2).getString("system"));
    }

    @Test
    public void parsesExamFinalAndEarlyFormsAndResultTable() throws Exception {
        String finalHtml = fixture("sdjtu-exam-final.html");
        SdjtuDirectStudyParser.ExamFormRequest fReq = SdjtuDirectStudyParser.parseExamForm(
                finalHtml, BASE + "xsks/xsksap_list", false, "");
        assertNotNull(fReq);
        assertEquals(BASE + "xsks/final_result", fReq.postUrl);
        assertEquals("2031-2032-1", fReq.term);
        assertEquals("student", fReq.params.get("pageMode"));
        assertEquals("current-F", fReq.params.get("xnxq01id"));
        assertEquals("q", fReq.params.get("xqlb"));

        String earlyHtml = fixture("sdjtu-exam-early.html");
        SdjtuDirectStudyParser.ExamFormRequest eReq = SdjtuDirectStudyParser.parseExamForm(
                earlyHtml, BASE + "xsks/stks_list", true, "2031-2032-1");
        assertNotNull(eReq);
        assertEquals(BASE + "xsks/early_result", eReq.postUrl);
        assertEquals("2031-2032-1", eReq.term);
        assertEquals("current-E", eReq.params.get("xnxq"));
        assertEquals("b", eReq.params.get("kslx"));

        // 脚本动态改 action 时返回 null，交由 WebView 兜底
        String scripted = finalHtml.replace("action=\"/jsxsd/xsks/final_result\"", "action=\"javascript:void(0)\"");
        assertNull(SdjtuDirectStudyParser.parseExamForm(scripted, BASE + "xsks/xsksap_list", false, ""));

        String resultHtml = "<table id='dataList'><tr><th>序号</th><th>校区</th><th>考试场次</th><th>课程编号</th><th>课程名称</th><th>授课教师</th><th>考试时间</th><th>考场</th><th>座位号</th><th>准考证号</th><th>备注</th><th>操作</th></tr>"
                + "<tr><td>1</td><td>无影山</td><td>1</td><td>DEMO1</td><td>高等数学</td><td>老师A</td><td>2031-12-24 09:00-11:00</td><td>示例楼101</td><td>09</td><td></td><td></td><td></td></tr>"
                + "<tr><td>2</td><td>无影山</td><td>2</td><td>&nbsp;</td><td>线性代数</td><td>老师B</td><td></td><td>-</td><td>&nbsp;</td><td></td><td></td><td></td></tr></table>"
                + "<a href='/jsxsd/xsks/next'>下一页</a>";
        SdjtuDirectStudyParser.ExamPageResult parsed =
                SdjtuDirectStudyParser.parseExamResult(resultHtml, BASE + "xsks/final_result");
        assertTrue(parsed.valid);
        assertEquals(2, parsed.exams.length());
        JSONObject first = parsed.exams.getJSONObject(0);
        assertEquals("高等数学", first.getString("name"));
        assertEquals("09", first.getString("seat"));
        assertFalse("授课教师不应识别为监考老师", first.has("invigilator"));
        JSONObject second = parsed.exams.getJSONObject(1);
        assertEquals("线性代数", second.getString("name"));
        assertFalse(second.has("code"));
        assertFalse(second.has("time"));
        assertFalse(second.has("room"));
        assertFalse(second.has("seat"));
        assertEquals(BASE + "xsks/next", parsed.nextPageUrl);

        String earlyResultHtml = "<table id='dataList'><tr><th>学年学期</th><th>课程编号</th><th>课程名称</th><th>考试周次</th><th>考试星期</th><th>考试节次</th><th>监考老师</th><th>考试教室</th><th>考试时间</th><th>考试类型</th></tr>"
                + "<tr><td>2031-2032-1</td><td>110632A</td><td>艺术导论</td><td>10</td><td>2</td><td>03-04</td><td>老师甲,老师乙</td><td>1A109</td><td>2031-05-12 10:15-<br>11:45</td><td>提前期末考试</td></tr>"
                + "<tr><td>2031-2032-1</td><td>330001X</td><td>外语口语（4）</td><td>18</td><td>2</td><td>01-04</td><td>ALEXANDER<br>IVANOV,ELENA<br>PETROVA</td><td>2C203</td><td>2031-07-07 08:30-11:45</td><td>提前期末考试</td></tr>"
                + "<tr><td>2031-2032-1</td><td>330002X</td><td>选修课</td><td>19</td><td>3</td><td>05-06</td><td>&nbsp;</td><td></td><td></td><td>提前期末考试</td></tr></table>";
        SdjtuDirectStudyParser.ExamPageResult earlyParsed =
                SdjtuDirectStudyParser.parseExamResult(earlyResultHtml, BASE + "xsks/early_result");
        assertTrue(earlyParsed.valid);
        assertEquals(3, earlyParsed.exams.length());
        assertEquals("老师甲, 老师乙", earlyParsed.exams.getJSONObject(0).getString("invigilator"));
        assertEquals("2031-05-12 10:15-11:45", earlyParsed.exams.getJSONObject(0).getString("time"));
        assertEquals("ALEXANDER IVANOV, ELENA PETROVA", earlyParsed.exams.getJSONObject(1).getString("invigilator"));
        assertEquals("2C203", earlyParsed.exams.getJSONObject(1).getString("room"));
        assertFalse(earlyParsed.exams.getJSONObject(1).has("seat"));
        assertEquals("选修课", earlyParsed.exams.getJSONObject(2).getString("name"));
        assertFalse(earlyParsed.exams.getJSONObject(2).has("invigilator"));
        assertFalse(earlyParsed.exams.getJSONObject(2).has("room"));
        assertFalse(earlyParsed.exams.getJSONObject(2).has("time"));
    }

    @Test
    public void parsesRoomsFormAndResultGridAndDetectsCampusCascade() throws Exception {
        String formHtml = fixture("sdjtu-room-conditions.html");
        // 默认北区：无需切校区，直接准备 POST
        JSONObject reqNorth = new JSONObject()
                .put("roomAction", "query")
                .put("roomConditions", new JSONObject()
                        .put("campus", "north")
                        .put("building", "north-A")
                        .put("week", "1")
                        .put("day", "2")
                        .put("requireBuilding", true));
        SdjtuDirectStudyParser.RoomFormPlan northPlan = SdjtuDirectStudyParser.parseRoomForm(
                formHtml, BASE + "kbcx/kbxx_classroom", reqNorth);
        assertTrue(northPlan.recognized);
        assertFalse(northPlan.needsWebViewCascade);
        assertTrue(northPlan.readyToPost);
        assertEquals(BASE + "kbcx/result", northPlan.postUrl);
        assertEquals("north", northPlan.postParams.get("xqbh"));
        assertEquals("north-A", northPlan.postParams.get("jxlbh"));
        assertEquals("from-a", northPlan.postParams.get("zc"));
        assertEquals("to-a", northPlan.postParams.get("zc2"));

        // 切到南区且未提供教学楼：需前端 JS onchange 刷新楼栋，正确触发 WebView 兜底
        JSONObject reqSouth = new JSONObject()
                .put("roomAction", "query")
                .put("roomConditions", new JSONObject().put("campus", "south").put("week", "1").put("day", "2"));
        SdjtuDirectStudyParser.RoomFormPlan southPlan = SdjtuDirectStudyParser.parseRoomForm(
                formHtml, BASE + "kbcx/kbxx_classroom", reqSouth);
        assertTrue(southPlan.recognized);
        assertTrue(southPlan.needsWebViewCascade);

        // 级联表单初始教学楼为空，但请求已携带上次记住的精确校区值与教学楼值：直接 HTTP POST
        String cascadeFormHtml = "<html><body><form action='/jsxsd/kbcx/kbxx_classroom_ifr'>"
                + "校区:<select name='xqbh' onchange='loadJxl()'>"
                + "<option value='' selected>---请选择---</option>"
                + "<option value='1'>示例校区A</option>"
                + "<option value='2'>示例校区B</option></select>"
                + "教学楼:<select name='jxlbh'><option value=''>---请选择---</option></select>"
                + "周次:<select name='zc1'><option value='16'>第16周</option></select>"
                + "星期:<select name='xq1'><option value='4'>星期四</option></select>"
                + "节次:<select name='jc1'><option value='01'>第1节</option></select>"
                + "</form></body></html>";
        JSONObject reqSaved = new JSONObject()
                .put("roomAction", "query")
                .put("roomConditions", new JSONObject()
                        .put("campus", "1").put("campusLabel", "示例校区A")
                        .put("building", "101").put("buildingLabel", "示例1号教学楼")
                        .put("week", "16").put("day", "4").put("period", ""));
        SdjtuDirectStudyParser.RoomFormPlan savedPlan = SdjtuDirectStudyParser.parseRoomForm(
                cascadeFormHtml, BASE + "kbcx/kbxx_classroom", reqSaved);
        assertTrue(savedPlan.recognized);
        assertFalse(savedPlan.needsWebViewCascade);
        assertTrue(savedPlan.readyToPost);
        assertEquals("1", savedPlan.postParams.get("xqbh"));
        assertEquals("101", savedPlan.postParams.get("jxlbh"));
        assertEquals("16", savedPlan.postParams.get("zc1"));
        assertEquals("01", savedPlan.postParams.get("jc1")); // 无空选项时不覆写为非法空串
        assertTrue(savedPlan.summary.contains("示例1号教学楼"));

        // 解析教室节次矩阵结果（对齐 sdjtu-rooms-grid.html）
        String gridHtml = fixture("sdjtu-rooms-grid.html");
        JSONObject gridResult = SdjtuDirectStudyParser.parseRoomResult(gridHtml, northPlan);
        assertNotNull(gridResult);
        JSONArray rooms = gridResult.getJSONArray("rooms");
        assertEquals(4, rooms.length());
        // 第1周星期二：示例101（1-2单周 -> 第1周占用）、示例102（已占用）、示例103（全空）、示例104（含图标待核实）
        assertEquals("busy", rooms.getJSONObject(0).getString("state"));
        assertEquals("busy", rooms.getJSONObject(1).getString("state"));
        assertEquals("free", rooms.getJSONObject(2).getString("state"));
        assertEquals("unknown", rooms.getJSONObject(3).getString("state"));
        assertEquals(2, rooms.getJSONObject(2).getJSONArray("periods").length());
    }

    @Test
    public void extractsMenuLinksWithWebVpnPrefix() {
        String menu = "<div id='LeftMenu1_divChildMenu'>"
                + "<a href='/jsxsd/xsks/xsksap_list'>考试安排查询</a>"
                + "<a href='/jsxsd/xsks/stks_list'>随堂考试查询</a>"
                + "<a href='/jsxsd/pyfa/pyfa_query'>培养方案执行计划</a>"
                + "<a href='/jsxsd/kbcx/kbxx_classroom'>教室课表查询</a></div>";
        SdjtuDirectStudyParser.MenuLinks links =
                SdjtuDirectStudyParser.extractMenuLinks(menu, BASE + "framework/xsMain.jsp");
        assertEquals(BASE + "xsks/xsksap_list", links.examFinalUrl);
        assertEquals(BASE + "xsks/stks_list", links.examEarlyUrl);
        assertEquals(BASE + "pyfa/pyfa_query", links.planUrl);
        assertEquals(BASE + "kbcx/kbxx_classroom", links.roomsUrl);
    }
}
