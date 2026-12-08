#!/usr/bin/env python3
"""Render the authenticated server's schedule snapshot. JSON stdin -> PDF stdout."""
import calendar
import io
import json
import os
import sys
from datetime import date, datetime, time, timedelta
from pathlib import Path
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4, landscape
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

FONT_PATHS = [os.environ.get('CALENDAR_PDF_FONT', ''),
              '/System/Library/Fonts/Supplemental/AppleGothic.ttf',
              '/System/Library/Fonts/Supplemental/Arial Unicode.ttf',
              '/usr/share/fonts/truetype/nanum/NanumGothic.ttf']
FONT = 'CalendarKorean'
GREEN = colors.HexColor('#286451')
INK = colors.HexColor('#263d38')
MUTED = colors.HexColor('#77867d')
BORDER = colors.HexColor('#d9e2dc')
BLUE = colors.HexColor('#e8f0ff')
RED = colors.HexColor('#fbe5e5')
YELLOW = colors.HexColor('#fff3c9')
WHITE = colors.white
PAGE_W, PAGE_H = landscape(A4)
MARGIN = 32
WIDTH = PAGE_W - MARGIN * 2


def register_font():
    for path in FONT_PATHS:
        if path and Path(path).is_file():
            try:
                pdfmetrics.registerFont(TTFont(FONT, path))
                return
            except Exception:
                continue
    raise RuntimeError('한글 PDF 글꼴을 찾을 수 없습니다. CALENDAR_PDF_FONT에 한글 TTF 경로를 지정하세요.')


def width(text, size):
    return pdfmetrics.stringWidth(str(text), FONT, size)


def fit(text, size, maximum):
    text = str(text).replace('\n', ' ')
    if width(text, size) <= maximum:
        return text
    while text and width(text + '…', size) > maximum:
        text = text[:-1]
    return text + '…'


def wrap(text, size, maximum):
    lines = []
    for paragraph in str(text or '').replace('\r', '').split('\n'):
        current = ''
        for character in paragraph:
            if current and width(current + character, size) > maximum:
                lines.append(current)
                current = character
            else:
                current += character
        lines.append(current)
    return lines or ['']


class ReportCanvas(canvas.Canvas):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.page_states = []

    def showPage(self):
        self.page_states.append(dict(self.__dict__))
        self._startPage()

    def save(self):
        total = len(self.page_states)
        for state in self.page_states:
            self.__dict__.update(state)
            self.setFont(FONT, 7)
            self.setFillColor(MUTED)
            self.drawRightString(PAGE_W - MARGIN, 18, f'{self._pageNumber} / {total}')
            self.drawString(MARGIN, 18, '일정표 보고')
            super().showPage()
        super().save()


def text(c, x, y, value, size=9, color=INK):
    c.setFont(FONT, size)
    c.setFillColor(color)
    c.drawString(x, y, str(value))


def header(c, data, heading):
    text(c, MARGIN, PAGE_H - 35, '일정표 보고', 8, GREEN)
    text(c, MARGIN, PAGE_H - 62, heading, 21)
    c.setFont(FONT, 9)
    c.setFillColor(MUTED)
    c.drawRightString(PAGE_W - MARGIN, PAGE_H - 37, fit(data['calendarName'], 9, 300))
    c.drawRightString(PAGE_W - MARGIN, PAGE_H - 53, '작성자: ' + data['reporter'])
    c.drawRightString(PAGE_W - MARGIN, PAGE_H - 68, '생성: ' + data['generatedAt'])


def active_on(event, day):
    first = datetime.fromisoformat(event['start'])
    last = datetime.fromisoformat(event['end'])
    midnight = datetime.combine(day, time())
    return first < midnight + timedelta(days=1) and last > midnight


def overview(c, data):
    year, month = map(int, data['month'].split('-'))
    events = data['events']
    header(c, data, f'{year}년 {month}월 일정표')
    shooting = sum(e['category'] == 'SHOOTING' for e in events)
    other = len(events) - shooting
    scope = '사격 일정만' if not data['includeOther'] else '사격 및 회의·기타 일정'
    text(c, MARGIN, PAGE_H - 88, f'사격 {shooting}건   |   회의·기타 {other}건   |   {scope}', 9, GREEN)
    weeks = calendar.Calendar(firstweekday=6).monthdatescalendar(year, month)
    left, top = MARGIN, PAGE_H - 110
    weekdays_h = 23
    grid_h = PAGE_H - 164
    cell_w, cell_h = WIDTH / 7, (grid_h - weekdays_h) / len(weeks)
    c.setFillColor(colors.HexColor('#eef3ee'))
    c.rect(left, top - weekdays_h, WIDTH, weekdays_h, fill=1, stroke=0)
    for column, label in enumerate(['일', '월', '화', '수', '목', '금', '토']):
        text(c, left + column * cell_w + cell_w / 2 - 4, top - 15, label, 9,
             colors.HexColor('#bb4646') if column in (0, 6) else MUTED)
    for week_index, week in enumerate(weeks):
        for column, day in enumerate(week):
            x = left + column * cell_w
            y = top - weekdays_h - (week_index + 1) * cell_h
            daily = sorted([e for e in events if active_on(e, day)], key=lambda e: (e['category'] != 'SHOOTING', e['start']))
            shots = [e for e in daily if e['category'] == 'SHOOTING']
            other_day = any(e['category'] == 'OTHER' for e in daily)
            conflict = len({e['owner'] for e in shots}) > 1
            background = RED if conflict else BLUE if shots else YELLOW if other_day else WHITE
            if day.month != month and not daily:
                background = colors.HexColor('#f7f8f5')
            c.setFillColor(background)
            c.rect(x, y, cell_w, cell_h, fill=1, stroke=0)
            if shots and other_day:
                path = c.beginPath()
                path.moveTo(x + cell_w * .55, y)
                path.lineTo(x + cell_w, y)
                path.lineTo(x + cell_w, y + cell_h * .38)
                path.close()
                c.setFillColor(YELLOW)
                c.drawPath(path, fill=1, stroke=0)
            holiday = data.get('holidays', {}).get(day.isoformat(), '')
            color = colors.HexColor('#c14343') if column in (0, 6) or holiday else INK
            if day.month != month:
                color = colors.HexColor('#a4afa7')
            text(c, x + 7, y + cell_h - 16, day.day, 10, color)
            if holiday:
                c.setFont(FONT, 6)
                c.setFillColor(colors.HexColor('#b85757'))
                c.drawRightString(x + cell_w - 5, y + cell_h - 15, fit(holiday, 6, cell_w - 30))
            line_y = y + cell_h - 31
            capacity = max(1, int((cell_h - 34) / 11))
            displayed = daily[:capacity]
            if len(daily) > capacity:
                displayed = daily[:max(0, capacity - 1)]
            for event in displayed:
                prefix = '[' + event['rangeCode'] + '] ' if event.get('rangeCode') else '기타 '
                label = prefix + (event.get('unitName') or event['title'])
                text(c, x + 6, line_y, fit(label, 7.2, cell_w - 12), 7.2)
                line_y -= 11
            if len(displayed) < len(daily):
                text(c, x + 6, line_y, f'+{len(daily) - len(displayed)}건 · 상세 목록 참조', 6.6, MUTED)
            c.setStrokeColor(BORDER)
            c.setLineWidth(.45)
            c.rect(x, y, cell_w, cell_h, fill=0, stroke=1)
    legend_y = 35
    for x, color, label in [(MARGIN, BLUE, '사격 일정'), (MARGIN + 110, RED, '다른 작성자와 사격 날짜 중복'), (MARGIN + 310, YELLOW, '회의·기타 일정')]:
        c.setFillColor(color)
        c.setStrokeColor(BORDER)
        c.rect(x, legend_y - 2, 10, 10, fill=1, stroke=1)
        text(c, x + 16, legend_y, label, 7.5, MUTED)
    c.showPage()


def period(event):
    value = event['startDate'] + '\n~ ' + event['endDate']
    if event['category'] == 'OTHER' and not event.get('allDay'):
        value += '\n' + event['start'][11:16] + ' ~ ' + event['end'][11:16]
    return value


def details(c, data):
    if not data['events']:
        return
    widths = [24, 86, 136, 50, 108, 100, 92, WIDTH - 596]
    labels = ['번호', '부대', '일정명', '구분', '일정 기간', '사격장 / 장소', '작성자', '메모']
    y = 0

    def new_page():
        header(c, data, data['month'] + ' 일정 상세 목록')
        text(c, MARGIN, PAGE_H - 86, f'총 {len(data["events"])}건 · 캘린더 월간 표에 표시된 일정의 전체 내용', 8, MUTED)
        top = PAGE_H - 103
        c.setFillColor(GREEN)
        c.rect(MARGIN, top - 25, WIDTH, 25, fill=1, stroke=0)
        x = MARGIN
        for label, column_w in zip(labels, widths):
            text(c, x + 6, top - 16, label, 8, WHITE)
            x += column_w
        return top - 25

    for number, event in enumerate(data['events'], 1):
        values = [str(number), event.get('unitName') or '부대 미입력', event['title'],
                  ('사격' if event['category'] == 'SHOOTING' else '회의·기타') + '\n' + event.get('phaseLabel', '조율 중'), period(event),
                  event.get('rangeName') if event['category'] == 'SHOOTING' else event.get('location', ''),
                  event['ownerName'], event.get('memo', '')]
        columns = [wrap(value, 8, column_w - 12) for value, column_w in zip(values, widths)]
        maximum = max(map(len, columns))
        offset = 0
        while offset < maximum:
            if not y or y - 38 < 33:
                if y:
                    c.showPage()
                y = new_page()
            available_lines = max(1, int((y - 38 - 14) / 11))
            chunk = min(32, maximum - offset, available_lines)
            height = max(33, chunk * 11 + 14)
            c.setFillColor(colors.HexColor('#f3f7ff') if event['category'] == 'SHOOTING' else colors.HexColor('#fffaf0'))
            c.rect(MARGIN, y - height, WIDTH, height, fill=1, stroke=0)
            x = MARGIN
            for index, (lines, column_w) in enumerate(zip(columns, widths)):
                content = lines[offset:offset + chunk]
                if offset and index < 7:
                    content = [str(number) if index == 0 else '계속' if index == 2 else '']
                for line_index, line in enumerate(content):
                    text(c, x + 6, y - 14 - line_index * 11, line, 8)
                c.setStrokeColor(BORDER)
                c.setLineWidth(.4)
                c.rect(x, y - height, column_w, height, fill=0, stroke=1)
                x += column_w
            y -= height
            offset += chunk
    if y:
        c.showPage()


def generate(data):
    register_font()
    output = io.BytesIO()
    c = ReportCanvas(output, pagesize=landscape(A4), pageCompression=1)
    c.setTitle(data['month'] + ' 일정표 보고')
    c.setAuthor(data['reporter'])
    overview(c, data)
    details(c, data)
    c.save()
    return output.getvalue()


if __name__ == '__main__':
    payload = json.load(sys.stdin)
    result = generate(payload)
    if len(sys.argv) > 1:
        Path(sys.argv[1]).write_bytes(result)
    else:
        sys.stdout.buffer.write(result)
