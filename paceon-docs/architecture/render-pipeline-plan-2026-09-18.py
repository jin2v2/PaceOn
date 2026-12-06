"""Source-backed static proposal diagram; emits sibling SVG/PNG without replacing old art."""
from html import escape
from pathlib import Path
import math
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
STEM = 'paceon-pipeline-plan-2026-09-18'
W, H = 1800, 2370
BG, INK, MUTED, LINE = '#F5F7FA', '#182C42', '#465B70', '#728497'
COLORS = {
    'done': ('#12684C', '#E8F5EE', '구현 코드 있음'),
    'partial': ('#8A6108', '#FFF5D6', '기반 있음 · 연결/전환'),
    'new': ('#AD431D', '#FFF0E8', '신규 구현 필요'),
    'note': ('#52677D', '#EDF1F6', '설계 메모'),
}
img = Image.new('RGB', (W, H), BG)
d = ImageDraw.Draw(img)
svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" role="img" aria-labelledby="title desc">',
       '<title id="title">PaceOn: Python 분석과 Java 저장으로 나눈 목표 흐름</title>',
       '<desc id="desc">위에서 아래로 워치와 폰, 백엔드, Kafka, HDFS, Python 분석, 결과 이벤트, Java DB 저장, 조회 API, 폰 리포트. 초록은 코드 존재, 노랑은 연결이나 전환 필요, 주황은 신규 구현. 보조 경로는 종료 이벤트, 분석 문맥, 뱃지와 주간 통계.</desc>',
       f'<rect width="{W}" height="{H}" fill="{BG}"/>',
       '<style>text{font-family:"Malgun Gothic","Noto Sans KR",sans-serif}</style>']

def font(size, bold=False):
    return ImageFont.truetype('C:/Windows/Fonts/malgunbd.ttf' if bold else 'C:/Windows/Fonts/malgun.ttf', size)

def text(x, y, value, size=25, color=INK, bold=False, max_width=None):
    f = font(size, bold)
    if max_width is not None:
        assert d.textlength(value, font=f) <= max_width, (value, max_width)
    d.text((x, y), value, font=f, fill=color)
    svg.append(f'<text x="{x}" y="{y+size}" font-size="{size}" fill="{color}" font-weight="{700 if bold else 400}">{escape(value)}</text>')

def rect(x, y, w, h, fill, stroke=None, r=16):
    d.rounded_rectangle((x, y, x+w, y+h), radius=r, fill=fill, outline=stroke, width=2)
    svg.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}"'+(f' stroke="{stroke}" stroke-width="2"' if stroke else '')+'/>')

def arrow(points, dashed=False):
    for (x1,y1),(x2,y2) in zip(points, points[1:]):
        length=math.hypot(x2-x1,y2-y1)
        if dashed:
            for start in range(0, int(length), 18):
                a,b=start/length,min(start+10,length)/length
                d.line((x1+(x2-x1)*a,y1+(y2-y1)*a,x1+(x2-x1)*b,y1+(y2-y1)*b), fill=LINE,width=3)
        else:
            d.line((x1,y1,x2,y2),fill=LINE,width=3)
    (px,py),(x,y)=points[-2:]
    angle=math.atan2(y-py,x-px)
    tip=[(x,y),(x-14*math.cos(angle)+7*math.sin(angle),y-14*math.sin(angle)-7*math.cos(angle)),(x-14*math.cos(angle)-7*math.sin(angle),y-14*math.sin(angle)+7*math.cos(angle))]
    d.polygon(tip,fill=LINE)
    svg.append('<polyline points="'+' '.join(f'{x},{y}' for x,y in points)+f'" fill="none" stroke="{LINE}" stroke-width="3"'+(' stroke-dasharray="10 8"' if dashed else '')+'/>')
    svg.append('<polygon points="'+' '.join(f'{x},{y}' for x,y in tip)+f'" fill="{LINE}"/>')

def box(x,y,w,h,title,lines,status='done',num=None):
    edge,fill,badge=COLORS[status]
    rect(x,y,w,h,fill,edge)
    text(x+22,y+12,badge,21,edge,True,w-44)
    label=f'{num:02d}  {title}' if num else title
    text(x+22,y+44,label,30 if w>800 else 27,INK,True,w-44)
    for i,line in enumerate(lines):
        text(x+22,y+90+i*31,line,24 if w>800 else 22,MUTED,False,w-44)

text(60,38,'PaceOn  |  데이터 파이프라인 구축 지도',43,INK,True)
text(60,103,'목표 구조: Python은 분석 · Java는 결과 저장과 서비스 후처리',29,INK)
text(60,151,'2026-09-18 · develop 885bd9a 소스 기준 / 화살표는 구축 목표 흐름입니다.',23,MUTED)
for i,status in enumerate(['done','partial','new']):
    edge,fill,badge=COLORS[status]
    x=60+i*560
    rect(x,204,535,44,fill,edge,10)
    text(x+15,210,badge,22,edge,True)

main=[
('워치 → 폰', ['센서·측정 시각 수집 → 화면 표시·로컬 보관', '배치 업로드 + 종료 선언 + 폰 이벤트·RPE'], 'done'),
('백엔드: 인증·원본 영속 접수', ['사용자·러닝 소유권·배치 순번 검증 → DB 원문 보관', 'DB 영속 접수 receipt · Kafka relay · 실패 복구'], 'done'),
('Kafka: 원본과 종료 신호를 분리', ['run.raw = 원문 배치 / run.ended = 백엔드 전송 완결', '종료·재처리 producer는 존재하지만 consumer 계약 조정 필요'], 'partial'),
('Python 원본 소비자 → HDFS', ['불변 JSON object + commit manifest · checksum·중복 검사', '원본 저장 확인 후 Kafka offset 확정'], 'done'),
('Python 분석 워커로 역할 이전', ['종료 신호 + HDFS 완결성 + 분석 context를 모두 확인', 'readiness 기반 재사용 / 영속 job·대기·재시도 제어 신규'], 'partial'),
('기존 Python 러닝 모델', ['청크 조립 → process_run_full → 거리·페이스·수행률·리포트', '러너 상태 변화 계산 / 결측 센서는 미지원으로 표시'], 'done'),
('Kafka: run.analysis.completed', ['Python → Java / 계산 결과 또는 결과 artifact 참조 전달', '계산 완료 신호이며, 아직 서비스 DB 저장 완료가 아님'], 'new'),
('Java 저장 워커 → PostgreSQL', ['계약·소유권·revision 검증 → 결과·상태·리포트 저장', '같은 트랜잭션으로 ready outbox 기록 → 중복 반영 방지'], 'new'),
('백엔드 리포트 조회 API', ['GET /api/runs/{run_id}/report 구현·DB 연결 필요', 'PROCESSING / READY / FAILED와 결과 revision 반환'], 'new'),
('폰: 분석 리포트 표시', ['기존 API 어댑터·리포트 화면 활용 / 새 결과 revision 반영', '실제 워치 → DB → 폰 전체 연결 시험 필요'], 'done'),
]
X,Y,BW,BH,GAP=60,280,1060,170,25
for i,(title,lines,status) in enumerate(main):
    y=Y+i*(BH+GAP)
    box(X,y,BW,BH,title,lines,status,i+1)
    if i<9:
        arrow([(590,y+BH+3),(590,y+BH+GAP-5)],dashed=i in (3,4,5,6,7,8))
        if i==2: text(620,y+BH+2,'run.raw',16,MUTED)

SX,SW=1240,500
box(SX,280,SW,265,'지금 먼저 합의할 사항',[
    'run.ended의 마지막 순번·총 샘플 수',
    '현재 producer payload에는 없음',
    '데이터 consumer는 필수로 요구',
    'header·reason·버전도 통일 필요',
    '토픽 생성과 함께 계약을 확정'], 'partial')
box(SX,620,SW,192,'분석을 깨우는 별도 신호',[
    'run.ended / run.reprocess',
    '종료가 먼저 와도 원본을 기다림',
    'RPE 후도착은 새 revision 재분석'], 'partial')
arrow([(1120,747),(1175,747),(1175,704),(1240,704)],True)
arrow([(1240,775),(1195,775),(1195,1110),(1120,1110)],True)
box(SX,875,SW,200,'백엔드 분석 context',[
    '사용자 상태·처방·RPE·폰 이벤트',
    '종료 metadata·버전·이전 이력',
    'fixture → 실제 조회 연결 필요'], 'new')
arrow([(1240,1015),(1220,1015),(1220,1180),(1120,1180)],True)
box(SX,1245,SW,200,'현재 구현과의 차이',[
    '현재: Java 제어 → Python HTTP',
    '목표: Python이 HDFS 직접 조회',
    'Java는 계산을 반복하지 않음'], 'note')
box(SX,1465,SW,165,'결과 전달 계약에 포함',[
    '입력·context·상태 버전과 hash',
    '모델 버전·capability·결과'], 'note')
box(SX,1660,SW,230,'저장 후 알림·후처리',[
    'run.report.ready 발행 연결 신규',
    '뱃지 소비·평가 코드는 이미 있음',
    '현재 위치: Java api-app',
    '전체 XP·보상 완료를 뜻하지 않음'], 'partial')
arrow([(1120,1723),(1240,1723)],True)
box(SX,1945,SW,265,'별도 Spark 주간 집계',[
    '확정 결과 snapshot → Spark',
    '집계 함수·테스트는 있음',
    '실제 입력·스케줄·DB/API 연결',
    '구현 필요 → 폰의 주간 통계',
    '단일 러닝 리포트의 필수 경로 아님'], 'partial')
arrow([(1120,1765),(1190,1765),(1190,2010),(1240,2010)],True)

rect(60,2255,1680,76,'#E7EDF4',None,14)
text(80,2264,'색은 구성요소의 구현 상태입니다. 초록도 운영 배포·전체 서비스 연결 완료를 의미하지 않습니다.',23,INK,True)
text(80,2300,'기존 모델·적재 코드는 재사용하고, 우선 종료 계약 → context → Python 워커 → Java DB 저장을 연결합니다.',22,MUTED)
svg.append('</svg>')
(ROOT/f'{STEM}.svg').write_text('\n'.join(svg),encoding='utf-8')
img.save(ROOT/f'{STEM}.png')
print(ROOT/f'{STEM}.png')
print(ROOT/f'{STEM}.svg')
