#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成《应用系统批量链路图谱与AI智能体》成果汇报 PPT"""
from pptx import Presentation
from pptx.util import Inches, Pt, Emu
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE
from pptx.chart.data import CategoryChartData
from pptx.enum.chart import XL_CHART_TYPE, XL_LEGEND_POSITION

# ---------- 配色 ----------
C_DARK   = RGBColor(0x1F, 0x38, 0x64)   # 深蓝主色
C_BLUE   = RGBColor(0x2E, 0x6D, 0xB4)   # 中蓝
C_LIGHT  = RGBColor(0xD6, 0xE4, 0xF0)   # 浅蓝
C_ACCENT = RGBColor(0xF2, 0xA9, 0x00)   # 橙色强调
C_GRAY   = RGBColor(0x59, 0x59, 0x59)   # 深灰
C_LGRAY  = RGBColor(0x8A, 0x8A, 0x8A)   # 浅灰
C_WHITE  = RGBColor(0xFF, 0xFF, 0xFF)
C_BG     = RGBColor(0xF5, 0xF7, 0xFA)   # 浅底
C_GREEN  = RGBColor(0x2E, 0x8B, 0x57)

prs = Presentation()
prs.slide_width = Inches(13.333)
prs.slide_height = Inches(7.5)
SW, SH = prs.slide_width, prs.slide_height
BLANK = prs.slide_layouts[6]


def add_rect(slide, x, y, w, h, fill, line=None, shadow=False, round_=False):
    shp = slide.shapes.add_shape(
        MSO_SHAPE.ROUNDED_RECTANGLE if round_ else MSO_SHAPE.RECTANGLE, x, y, w, h)
    shp.fill.solid()
    shp.fill.fore_color.rgb = fill
    if line is None:
        shp.line.fill.background()
    else:
        shp.line.color.rgb = line
        shp.line.width = Pt(1)
    shp.shadow.inherit = False
    if round_:
        try:
            shp.adjustments[0] = 0.08
        except Exception:
            pass
    return shp


def add_text(slide, x, y, w, h, text, size=18, color=C_DARK, bold=False,
             align=PP_ALIGN.LEFT, anchor=MSO_ANCHOR.TOP, font='微软雅黑', spacing=1.0):
    tb = slide.shapes.add_textbox(x, y, w, h)
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = anchor
    tf.margin_left = Emu(0); tf.margin_right = Emu(0)
    tf.margin_top = Emu(0); tf.margin_bottom = Emu(0)
    lines = text.split('\n')
    for i, line in enumerate(lines):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.alignment = align
        p.line_spacing = spacing
        r = p.add_run()
        r.text = line
        r.font.size = Pt(size)
        r.font.bold = bold
        r.font.color.rgb = color
        r.font.name = font
    return tb


def content_header(slide, title, subtitle=None, idx=None):
    """内容页顶部标题条"""
    add_rect(slide, 0, 0, SW, Inches(1.15), C_DARK)
    add_rect(slide, 0, Inches(1.15), SW, Inches(0.06), C_ACCENT)
    add_text(slide, Inches(0.6), Inches(0.18), Inches(11), Inches(0.8),
             title, size=26, color=C_WHITE, bold=True, anchor=MSO_ANCHOR.MIDDLE)
    if subtitle:
        add_text(slide, Inches(0.62), Inches(0.78), Inches(11), Inches(0.35),
                 subtitle, size=13, color=C_LIGHT)
    if idx:
        add_text(slide, Inches(12.2), Inches(0.18), Inches(0.9), Inches(0.8),
                 idx, size=14, color=C_LIGHT, align=PP_ALIGN.RIGHT, anchor=MSO_ANCHOR.MIDDLE)


def bullet_block(slide, x, y, w, h, items, size=16, color=C_GRAY, gap=8,
                 marker_color=C_ACCENT, bold_head=False):
    """带圆点标记的要点块"""
    tb = slide.shapes.add_textbox(x, y, w, h)
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = Emu(0); tf.margin_right = Emu(0)
    tf.margin_top = Emu(0); tf.margin_bottom = Emu(0)
    for i, item in enumerate(items):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.space_after = Pt(gap)
        p.line_spacing = 1.12
        rm = p.add_run(); rm.text = '▍ '
        rm.font.size = Pt(size); rm.font.bold = True
        rm.font.color.rgb = marker_color; rm.font.name = '微软雅黑'
        r = p.add_run(); r.text = item
        r.font.size = Pt(size); r.font.color.rgb = color; r.font.name = '微软雅黑'
        if bold_head and '：' in item:
            head, rest = item.split('：', 1)
            r.text = ''
            rh = p.add_run(); rh.text = head + '：'
            rh.font.size = Pt(size); rh.font.bold = True; rh.font.color.rgb = C_DARK; rh.font.name = '微软雅黑'
            rr = p.add_run(); rr.text = rest
            rr.font.size = Pt(size); rr.font.color.rgb = color; rr.font.name = '微软雅黑'
    return tb


# ================= Slide 1 封面 =================
s = prs.slides.add_slide(BLANK)
add_rect(s, 0, 0, SW, SH, C_DARK)
# 装饰色块
add_rect(s, 0, Inches(5.9), SW, Inches(0.12), C_ACCENT)
add_rect(s, Inches(0.9), Inches(1.5), Inches(0.16), Inches(2.6), C_ACCENT)
add_text(s, Inches(1.3), Inches(1.5), Inches(11), Inches(0.6),
         '创新成果汇报', size=20, color=C_ACCENT, bold=True)
add_text(s, Inches(1.3), Inches(2.15), Inches(11.2), Inches(2.0),
         '应用系统批量链路图谱\n与 AI 智能体', size=44, color=C_WHITE, bold=True, spacing=1.1)
add_text(s, Inches(1.3), Inches(4.5), Inches(11), Inches(0.6),
         '图谱底座 × 智能交互 —— 全景可视 · 批量构建 · 智能问答',
         size=18, color=C_LIGHT)
add_text(s, Inches(1.3), Inches(6.3), Inches(11), Inches(0.5),
         '汇报人：XXX        日期：2026 年 11 月', size=15, color=C_LIGHT)

# ================= Slide 2 汇报框架 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '汇报框架', '从背景痛点到成果价值，六个部分', '01')
items = [
    ('01', '背景与目标', '业务痛点与建设目标'),
    ('02', '建设成果', '总体架构与图谱底座'),
    ('03', '核心能力', '图谱四大能力 + AI 智能体'),
    ('04', '创新点', '四项核心创新'),
    ('05', '应用价值', '成效与价值体现'),
    ('06', '后续规划', '扩面 · 深化 · 固化'),
]
x0, y0, cw, ch, gap = Inches(0.8), Inches(1.7), Inches(3.7), Inches(1.5), Inches(0.35)
for i, (no, title, desc) in enumerate(items):
    col = i % 3; row = i // 3
    x = x0 + col * (cw + Inches(0.4))
    y = y0 + row * (ch + Inches(0.45))
    add_rect(s, x, y, cw, ch, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, y, Inches(0.12), ch, C_ACCENT)
    add_text(s, x + Inches(0.3), y + Inches(0.22), Inches(1.2), Inches(0.7),
             no, size=30, color=C_BLUE, bold=True)
    add_text(s, x + Inches(1.25), y + Inches(0.3), cw - Inches(1.4), Inches(0.6),
             title, size=19, color=C_DARK, bold=True)
    add_text(s, x + Inches(0.3), y + Inches(0.95), cw - Inches(0.6), Inches(0.5),
             desc, size=13, color=C_GRAY)

# ================= Slide 3 背景与痛点 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '一、背景与痛点', '为什么需要建设批量链路图谱与 AI 智能体', '02')
bullet_block(s, Inches(0.7), Inches(1.55), Inches(12), Inches(5.3), [
    '业务系统数量与跨系统调用关系持续增长，依赖关系日益复杂',
    '应用间依赖长期依靠人工梳理与分散文档维护，信息维护成本高',
    '链路信息不全、更新滞后、口径不统一，缺乏统一可信的视图',
    '生产运行、变更评审、故障应急等工作较多依赖个人经验',
    '链路核查耗时且易遗漏，变更影响难以全面评估',
    '行业已普遍采用图谱化方式沉淀系统拓扑，并结合智能问答提升运维效率',
], size=18, gap=14)

# ================= Slide 4 建设目标 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '一、建设目标', '全景可视 · 批量构建 · 智能问答', '02')
# 三个目标卡片
goals = [
    ('全景可视', '以图谱形式沉淀系统拓扑\n分层展开的系统级全景视图', C_BLUE),
    ('批量构建', '多源数据驱动批量发现成图\n替代逐系统人工登记', C_GREEN),
    ('智能问答', '自然语言交互与分析编排\n即时应答、附依据解释', C_ACCENT),
]
gw = Inches(3.7); gx = Inches(0.8); gy = Inches(1.75); gh = Inches(2.4); ggap = Inches(0.4)
for i, (t, d, col) in enumerate(goals):
    x = gx + i * (gw + ggap)
    add_rect(s, x, gy, gw, gh, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, gy, gw, Inches(0.9), col, round_=False)
    add_text(s, x, gy + Inches(0.15), gw, Inches(0.6), t, size=22, color=C_WHITE,
             bold=True, align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_text(s, x + Inches(0.3), gy + Inches(1.1), gw - Inches(0.6), Inches(1.2),
             d, size=15, color=C_GRAY, align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
add_text(s, Inches(0.8), Inches(4.6), Inches(12), Inches(0.6),
         '形成「图谱底座 + 智能交互」一体化能力', size=20, color=C_DARK, bold=True)
add_text(s, Inches(0.8), Inches(5.2), Inches(12), Inches(1.2),
         '为运行监控、变更管理、故障溯源与知识沉淀提供统一支撑，\n让链路关系从"分散文档"升级为"可查询、可分析、可复用"的系统知识资产。',
         size=16, color=C_GRAY, spacing=1.2)

# ================= Slide 5 总体架构 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '二、建设成果 · 总体架构', '图谱底座 + 应用服务 + AI 智能体', '03')
layers = [
    ('智能交互层', 'AI 智能体：自然语言问询 → 意图转查询 → 附依据解释 → 多步编排', C_ACCENT),
    ('应用服务层', 'Spring Boot 后端（检索/溯源/拓扑/导出）+ React 前端（六大功能）', C_BLUE),
    ('图谱底座层', 'NebulaGraph 图数据库：节点、边、属性，统一建模与版本化存储', C_GREEN),
    ('数据构建层', '批量导入管线：多源解析 → 成图 → 增量更新 → 数据校验', C_DARK),
]
ly = Inches(1.55); lh = Inches(1.05); lgap = Inches(0.18)
for i, (t, d, col) in enumerate(layers):
    y = ly + i * (lh + lgap)
    add_rect(s, Inches(0.8), y, Inches(2.6), lh, col, round_=True)
    add_text(s, Inches(0.8), y, Inches(2.6), lh, t, size=17, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_rect(s, Inches(3.55), y, Inches(9.0), lh, C_WHITE, line=C_LIGHT, round_=True)
    add_text(s, Inches(3.85), y, Inches(8.5), lh, d, size=15, color=C_GRAY,
             anchor=MSO_ANCHOR.MIDDLE)
add_text(s, Inches(0.8), Inches(6.35), Inches(12), Inches(0.5),
         '技术栈：Spring Boot 3.2 · React · NebulaGraph 3.6 · OpenAI 兼容大模型 · Docker Compose 部署',
         size=13, color=C_LGRAY)

# ================= Slide 6 图谱核心能力 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '三、核心能力 · 批量链路图谱', '四大核心能力，构建可信链路底座', '04')
caps = [
    ('01', '多源数据批量发现与成图', '基于配置数据、调用日志与链路追踪信息批量解析生成依赖关系，替代逐系统人工登记'),
    ('02', '统一建模与版本化存储', '标准化模型描述节点、边及属性，支持增量更新与变更留痕，信息鲜度可持续维护'),
    ('03', '多维检索与影响面分析', '按系统、接口、变更事项等维度输出上下游依赖及影响清单，辅助决策'),
    ('04', '可视化浏览与开放服务', '图谱界面 + 标准接口，向监控、变更、应急等既有平台提供复用能力'),
]
cx = Inches(0.8); cy = Inches(1.55); cwd = Inches(5.9); cwd2 = Inches(5.9); chh = Inches(2.35); cgap = Inches(0.4)
positions = [(cx, cy), (cx + cwd + cgap, cy), (cx, cy + chh + Inches(0.3)), (cx + cwd + cgap, cy + chh + Inches(0.3))]
for (no, t, d), (x, y) in zip(caps, positions):
    add_rect(s, x, y, cwd, chh, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, y, Inches(0.12), chh, C_ACCENT)
    add_text(s, x + Inches(0.35), y + Inches(0.2), Inches(1.2), Inches(0.7),
             no, size=26, color=C_BLUE, bold=True)
    add_text(s, x + Inches(1.3), y + Inches(0.28), cwd - Inches(1.5), Inches(0.7),
             t, size=17, color=C_DARK, bold=True)
    add_text(s, x + Inches(0.35), y + Inches(1.0), cwd - Inches(0.7), Inches(1.2),
             d, size=13.5, color=C_GRAY, spacing=1.15)

# ================= Slide 7 图谱数据规模（图表） =================
s = prs.slides.add_slide(BLANK)
content_header(s, '三、核心能力 · 数据规模', '已纳管的图谱数据规模（实测）', '04')
add_text(s, Inches(0.7), Inches(1.4), Inches(12), Inches(0.5),
         '以应用系统为主体，横向覆盖多类系统，纵向贯通完整调用链路，沉淀可分层展开的系统级全景视图。',
         size=15, color=C_GRAY)
# 柱状图：节点
chart_data = CategoryChartData()
chart_data.categories = ['作业节点', '工程节点', '文件节点']
chart_data.add_series('节点数', (4000, 4, 10053))
gframe = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED,
                            Inches(0.7), Inches(2.0), Inches(5.7), Inches(4.6), chart_data)
chart = gframe.chart
chart.has_title = True
chart.chart_title.text_frame.text = '图谱节点规模'
chart.chart_title.text_frame.paragraphs[0].runs[0].font.size = Pt(14)
chart.has_legend = False
plot = chart.plots[0]
plot.gap_width = 80
series = plot.series[0]
series.format.fill.solid()
series.format.fill.fore_color.rgb = C_BLUE
# 边规模文字
add_rect(s, Inches(6.8), Inches(2.0), Inches(5.8), Inches(4.6), C_WHITE, line=C_LIGHT, round_=True)
add_text(s, Inches(7.1), Inches(2.25), Inches(5.2), Inches(0.5),
         '图谱关系（边）规模', size=17, color=C_DARK, bold=True)
edges = [
    ('BELONGS_TO（作业属于工程）', '4000'),
    ('DEPENDS_ON_JOB（作业依赖作业）', '7484'),
    ('INPUT_FILE（作业输入文件）', '4976'),
    ('OUTPUT_FILE（作业输出文件）', '5077'),
]
ey = Inches(2.95)
for name, val in edges:
    add_rect(s, Inches(7.1), ey, Inches(5.2), Inches(0.72), C_BG, round_=True)
    add_text(s, Inches(7.3), ey, Inches(3.6), Inches(0.72), name, size=13, color=C_GRAY,
             anchor=MSO_ANCHOR.MIDDLE)
    add_text(s, Inches(10.6), ey, Inches(1.5), Inches(0.72), val, size=18, color=C_ACCENT,
             bold=True, align=PP_ALIGN.RIGHT, anchor=MSO_ANCHOR.MIDDLE)
    ey += Inches(0.82)

# ================= Slide 8 AI 智能体 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '三、核心能力 · AI 智能体', '图谱之上的自然语言交互层与分析编排层', '05')
add_rect(s, Inches(0.7), Inches(1.5), Inches(12), Inches(0.75), C_LIGHT, round_=True)
add_text(s, Inches(0.95), Inches(1.5), Inches(11.5), Inches(0.75),
         '定位：不替代既有监控、流程与工单系统，而是叠加在图谱之上的智能交互与分析能力',
         size=15, color=C_DARK, bold=True, anchor=MSO_ANCHOR.MIDDLE)
ai_caps = [
    ('意图理解与查询转换', '将"某系统上游依赖有哪些""变更涉及哪些下游"等自然语言意图转换为图谱查询'),
    ('附依据的链路解释', '结合图谱拓扑与制度、预案、历史工单等知识，给出可追溯的链路解释与处置参考'),
    ('多步分析编排', '按场景编排多步查询、比对与汇总，输出结构化结论，从"查得到"到"用得上"'),
    ('知识沉淀与可追溯', '沉淀高频问题与结论形成可复用知识，回答可追溯至图谱节点与来源，保留人工确认'),
]
ax = Inches(0.7); ay = Inches(2.5); aw = Inches(5.9); ah = Inches(1.95); agap = Inches(0.4)
pos = [(ax, ay), (ax + aw + agap, ay), (ax, ay + ah + Inches(0.25)), (ax + aw + agap, ay + ah + Inches(0.25))]
for (t, d), (x, y) in zip(ai_caps, pos):
    add_rect(s, x, y, aw, ah, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, y, aw, Inches(0.55), C_BLUE, round_=False)
    add_text(s, x + Inches(0.25), y, aw - Inches(0.5), Inches(0.55), t, size=15, color=C_WHITE,
             bold=True, anchor=MSO_ANCHOR.MIDDLE)
    add_text(s, x + Inches(0.25), y + Inches(0.7), aw - Inches(0.5), Inches(1.1),
             d, size=13, color=C_GRAY, spacing=1.15)

# ================= Slide 9 协同应用场景 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '四、协同应用场景', '图谱 + 智能体，四大场景落地', '06')
scenes = [
    ('故障定位与应急处置', '告警触发后，智能体沿图谱收敛可疑链路，给出上下游影响范围与关联系统清单，缩短排查路径'),
    ('变更影响评估', '变更前置环节自动比对图谱依赖，输出受影响系统、接口及责任团队建议清单，辅助评审决策'),
    ('日常问询与知识服务', '运维、开发、测试人员自然语言查询系统关系、归属与历史经验，减少跨团队反复确认'),
    ('架构治理与台账校准', '通过图谱比对识别孤立节点、冗余调用与登记缺失，支撑系统台账持续更新'),
]
sy = Inches(1.6); sh = Inches(1.25); sgap = Inches(0.2)
for i, (t, d) in enumerate(scenes):
    y = sy + i * (sh + sgap)
    add_rect(s, Inches(0.8), y, Inches(3.3), sh, C_DARK, round_=True)
    add_text(s, Inches(0.8), y, Inches(3.3), sh, t, size=16, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_rect(s, Inches(4.25), y, Inches(8.3), sh, C_WHITE, line=C_LIGHT, round_=True)
    add_text(s, Inches(4.55), y, Inches(7.8), sh, d, size=14, color=C_GRAY,
             anchor=MSO_ANCHOR.MIDDLE, spacing=1.1)

# ================= Slide 10 主要创新点 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '五、主要创新点', '四项核心创新，形成差异化优势', '07')
innov = [
    ('批量化构建方式', '由"逐系统人工绘图"转为多源数据驱动的批量链路发现与成图，解决异构数据口径不一、人工登记难以持续维护的难点，显著提升建设效率与信息鲜度'),
    ('确定性图谱与智能体融合', '以图谱中的确定性拓扑关系作为智能体的事实依据，缓解通用模型在内部系统关系上的臆答问题，使结论可解释、可追溯'),
    ('面向场景的分析编排', '将影响面分析、变更评估、故障收敛等固化为可复用的多步编排能力，实现从"查得到"到"看得懂、用得上"的闭环'),
    ('组织级资产化沉淀', '链路关系、责任归属与处置经验统一入图并版本化管理，形成可持续演进、可跨团队复用的系统知识资产'),
]
iy = Inches(1.55); ih = Inches(1.28); igap = Inches(0.16)
for i, (t, d) in enumerate(innov):
    y = iy + i * (ih + igap)
    add_rect(s, Inches(0.8), y, Inches(0.7), ih, C_ACCENT, round_=True)
    add_text(s, Inches(0.8), y, Inches(0.7), ih, f'0{i+1}', size=20, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_rect(s, Inches(1.65), y, Inches(10.9), ih, C_WHITE, line=C_LIGHT, round_=True)
    add_text(s, Inches(1.9), y + Inches(0.12), Inches(10.4), Inches(0.5), t, size=16, color=C_DARK, bold=True)
    add_text(s, Inches(1.9), y + Inches(0.62), Inches(10.4), Inches(0.6), d, size=12.5, color=C_GRAY, spacing=1.1)

# ================= Slide 11 应用价值 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '六、应用价值', '四大价值，量化成效', '08')
values = [
    ('技术架构优化', '统一系统链路视图与数据口径，消除分散文档造成的信息孤岛', C_BLUE),
    ('生产风险降低', '变更影响识别前置、故障排查范围收敛，减少关联遗漏与处置时长', C_GREEN),
    ('成本节约', '链路梳理由人工登记转为自动发现与增量更新，减少重复梳理与跨团队沟通投入', C_ACCENT),
    ('效能提升', '链路问询由多方确认转为即时应答，缩短熟悉系统关系周期，沉淀知识资产', C_DARK),
]
vx = Inches(0.8); vy = Inches(1.6); vw = Inches(5.9); vh = Inches(2.35); vgap = Inches(0.4)
pos = [(vx, vy), (vx + vw + vgap, vy), (vx, vy + vh + Inches(0.3)), (vx + vw + vgap, vy + vh + Inches(0.3))]
for (t, d, col), (x, y) in zip(values, pos):
    add_rect(s, x, y, vw, vh, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, y, vw, Inches(0.7), col, round_=False)
    add_text(s, x, y, vw, Inches(0.7), t, size=18, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_text(s, x + Inches(0.35), y + Inches(0.85), vw - Inches(0.7), Inches(1.4),
             d, size=14, color=C_GRAY, spacing=1.2, anchor=MSO_ANCHOR.MIDDLE)

# ================= Slide 12 系统功能演示 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '六、系统功能演示', '前端六大功能 + 后端接口能力', '09')
add_text(s, Inches(0.7), Inches(1.4), Inches(12), Inches(0.5),
         '面向运维、开发、测试人员的一体化可视化平台，覆盖检索、溯源、统计与智能问答。',
         size=15, color=C_GRAY)
funcs = [
    ('作业检索', '按工程/作业名检索，分页排序，支持 CSV 导出'),
    ('文件检索', '按文件名/归属检索，查看输入输出文件关系'),
    ('链路溯源', '以作业为起点，上下游走查依赖路径与影响范围'),
    ('异常统计', '按子系统/报错类型统计，下钻到具体处置方案'),
    ('AI 助手', '自然语言问询，链路解读与对话式分析'),
    ('子系统拓扑', '工程级全景拓扑图，分层展开可视化'),
]
fx = Inches(0.7); fy = Inches(2.0); fw = Inches(3.85); fh = Inches(1.5); fgap = Inches(0.2)
for i, (t, d) in enumerate(funcs):
    col = i % 3; row = i // 3
    x = fx + col * (fw + fgap)
    y = fy + row * (fh + Inches(0.25))
    add_rect(s, x, y, fw, fh, C_WHITE, line=C_LIGHT, round_=True)
    add_rect(s, x, y, fw, Inches(0.5), C_BLUE, round_=False)
    add_text(s, x, y, fw, Inches(0.5), t, size=15, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_text(s, x + Inches(0.25), y + Inches(0.62), fw - Inches(0.5), Inches(0.8),
             d, size=12.5, color=C_GRAY, spacing=1.1)

# ================= Slide 13 后续规划 =================
s = prs.slides.add_slide(BLANK)
content_header(s, '七、后续推广计划', '扩面 · 深化 · 固化 · 输出', '10')
plans = [
    ('扩面', '扩大纳管范围，分批纳入更多系统与业务域，完善责任归属与运行指标关联'),
    ('深化', '拓展智能体场景，对接监控告警、变更流程与应急预案，形成场景化能力清单'),
    ('固化', '明确图谱数据准入口径、更新责任及智能体使用规范，纳入日常运维流程'),
    ('输出', '编制操作指引与案例集，在范围内复制推广，按需参与同业交流'),
]
py = Inches(1.6); ph = Inches(1.15); pgap = Inches(0.22)
for i, (t, d) in enumerate(plans):
    y = py + i * (ph + pgap)
    add_rect(s, Inches(0.8), y, Inches(2.2), ph, C_DARK, round_=True)
    add_text(s, Inches(0.8), y, Inches(2.2), ph, t, size=20, color=C_WHITE, bold=True,
             align=PP_ALIGN.CENTER, anchor=MSO_ANCHOR.MIDDLE)
    add_rect(s, Inches(3.15), y, Inches(9.4), ph, C_WHITE, line=C_LIGHT, round_=True)
    add_text(s, Inches(3.45), y, Inches(8.8), ph, d, size=15, color=C_GRAY,
             anchor=MSO_ANCHOR.MIDDLE, spacing=1.1)

# ================= Slide 14 结束页 =================
s = prs.slides.add_slide(BLANK)
add_rect(s, 0, 0, SW, SH, C_DARK)
add_rect(s, 0, Inches(3.55), SW, Inches(0.12), C_ACCENT)
add_text(s, Inches(1.0), Inches(2.5), Inches(11.3), Inches(1.2),
         '感谢聆听', size=54, color=C_WHITE, bold=True, align=PP_ALIGN.CENTER)
add_text(s, Inches(1.0), Inches(3.9), Inches(11.3), Inches(0.7),
         '应用系统批量链路图谱与 AI 智能体 · 创新成果汇报',
         size=20, color=C_LIGHT, align=PP_ALIGN.CENTER)
add_text(s, Inches(1.0), Inches(5.2), Inches(11.3), Inches(0.6),
         '恳请各位领导批评指正', size=16, color=C_LIGHT, align=PP_ALIGN.CENTER)

out = '/home/joyce/nebula_graph_manager/应用系统批量链路图谱与AI智能体-成果汇报.pptx'
prs.save(out)
print('已生成:', out, '共', len(prs.slides.__iter__.__self__._sldIdLst), '页')
