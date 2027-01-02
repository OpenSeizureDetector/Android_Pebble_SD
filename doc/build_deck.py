import random
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.oxml import parse_xml
from pptx.oxml.ns import qn

REPO = "/home/graham/osd/Android_Pebble_SD"
OUT = f"{REPO}/doc/OSD_V5.2_5.3_Feature_Intro.pptx"

BG = "FFF8EC"
DARK = "2D3436"
TEAL = "1B998B"
ORANGE = "FF7F50"
BLUE = "0984E3"
GREEN = "00B894"
RED = "D63031"
YELLOW = "FFD93D"
GREY = "B2BEC3"
LIGHT = "E0F7F4"
WHITE = "FFFFFF"

MORPH = (
    '<mc:AlternateContent xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006" '
    'xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">'
    '<mc:Choice xmlns:p159="http://schemas.microsoft.com/office/powerpoint/2015/09/main" '
    'xmlns:p14="http://schemas.microsoft.com/office/powerpoint/2010/main" Requires="p159">'
    '<p:transition spd="slow" p14:dur="1200"><p159:morph option="byObject"/></p:transition>'
    '</mc:Choice><mc:Fallback><p:transition spd="slow"><p:fade/></p:transition></mc:Fallback>'
    '</mc:AlternateContent>'
)

prs = Presentation()
prs.slide_width = Inches(13.333)
prs.slide_height = Inches(7.5)
BLANK = prs.slide_layouts[6]


def new_slide(notes, morph=False):
    s = prs.slides.add_slide(BLANK)
    s.background.fill.solid()
    s.background.fill.fore_color.rgb = RGBColor.from_string(BG)
    s.notes_slide.notes_text_frame.text = notes
    if morph:
        el = s._element
        anchor = el.find(qn("p:clrMapOvr"))
        if anchor is None:
            anchor = el.find(qn("p:cSld"))
        anchor.addnext(parse_xml(MORPH))
    return s


def shape(s, name, kind, x, y, w, h, fill=None, line=None, lw=2.0, rounded=None):
    shp = s.shapes.add_shape(kind, Inches(x), Inches(y), Inches(w), Inches(h))
    shp.name = name
    if fill:
        shp.fill.solid()
        shp.fill.fore_color.rgb = RGBColor.from_string(fill)
    else:
        shp.fill.background()
    if line:
        shp.line.color.rgb = RGBColor.from_string(line)
        shp.line.width = Pt(lw)
    else:
        shp.line.fill.background()
    shp.shadow.inherit = False
    if rounded is not None:
        shp.adjustments[0] = rounded
    return shp


def write(shp, text, size=18, color=DARK, bold=False, align=PP_ALIGN.CENTER,
          anchor=MSO_ANCHOR.MIDDLE):
    tf = shp.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = anchor
    tf.margin_left = tf.margin_right = Inches(0.08)
    tf.margin_top = tf.margin_bottom = Inches(0.04)
    for i, line in enumerate(text.split("\n")):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.alignment = align
        r = p.add_run()
        r.text = line
        r.font.size = Pt(size)
        r.font.bold = bold
        r.font.color.rgb = RGBColor.from_string(color)
    return shp


def label(s, name, x, y, w, h, text, size=18, color=DARK, bold=False,
          align=PP_ALIGN.LEFT, anchor=MSO_ANCHOR.TOP):
    shp = s.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    shp.name = name
    return write(shp, text, size, color, bold, align, anchor)


def caption(s, title, body):
    label(s, "cap_title", 0.6, 0.3, 12.1, 0.9, title, 34, DARK, True, PP_ALIGN.CENTER,
          MSO_ANCHOR.MIDDLE)
    label(s, "cap_body", 0.6, 1.15, 12.1, 0.7, body, 19, "636E72", False, PP_ALIGN.CENTER)


def phone(s, p, x, y, screen=LIGHT):
    shape(s, p + "_body", MSO_SHAPE.ROUNDED_RECTANGLE, x, y, 2.4, 4.4, fill=DARK, rounded=0.12)
    shape(s, p + "_screen", MSO_SHAPE.ROUNDED_RECTANGLE, x + 0.15, y + 0.3, 2.1, 3.8,
          fill=screen, rounded=0.05)
    shape(s, p + "_cam", MSO_SHAPE.OVAL, x + 1.1, y + 0.1, 0.16, 0.16, fill="636E72")


def mascot(s, p, x, y, d=1.2, mood="happy"):
    shape(s, p + "_body", MSO_SHAPE.OVAL, x, y, d, d, fill=YELLOW, line=DARK, lw=2.5)
    e = 0.16 * d
    shape(s, p + "_eyeL", MSO_SHAPE.OVAL, x + 0.3 * d, y + 0.33 * d, e, e, fill=DARK)
    shape(s, p + "_eyeR", MSO_SHAPE.OVAL, x + 0.54 * d, y + 0.33 * d, e, e, fill=DARK)
    shape(s, p + "_mouth", MSO_SHAPE.ROUNDED_RECTANGLE, x + 0.3 * d, y + 0.66 * d,
          0.4 * d, 0.09 * d, fill=DARK, rounded=0.5)


def bubble(s, p, x, y, w, h, text, size=16):
    b = shape(s, p, MSO_SHAPE.ROUNDED_RECTANGLE, x, y, w, h, fill=WHITE, line=DARK, lw=2,
              rounded=0.25)
    write(b, text, size, DARK, True)


def info_icon(s, name, x, y, d=0.45):
    c = shape(s, name, MSO_SHAPE.OVAL, x, y, d, d, fill=BLUE)
    write(c, "i", int(d * 36), WHITE, True)


def alarm_icon(s, name, x, y, d=0.45):
    t = shape(s, name, MSO_SHAPE.ISOSCELES_TRIANGLE, x, y, d * 1.1, d, fill=ORANGE)
    write(t, "!", int(d * 30), WHITE, True, anchor=MSO_ANCHOR.BOTTOM)


def tick(s, name, x, y, d=0.9):
    c = shape(s, name, MSO_SHAPE.OVAL, x, y, d, d, fill=GREEN)
    write(c, "\u2713", int(d * 40), WHITE, True)


def qr(s, x, y, size):
    shape(s, "qbg", MSO_SHAPE.RECTANGLE, x - 0.08, y - 0.08, size + 0.16, size + 0.16, fill=WHITE)
    rnd = random.Random(7)
    n = 9
    cell = size / n
    for r in range(n):
        for c in range(n):
            # Three corner finder squares, then random modules
            corner = (r < 3 and c < 3) or (r < 3 and c >= n - 3) or (r >= n - 3 and c < 3)
            on = corner or rnd.random() < 0.5
            if on:
                shape(s, f"q{r}_{c}", MSO_SHAPE.RECTANGLE, x + c * cell, y + r * cell,
                      cell, cell, fill=DARK)


def clear_qr_names():
    return None


def waves(s, cx, cy, d, names=("w1", "w2", "w3")):
    for i, nm in enumerate(names):
        dd = d[i]
        shape(s, nm, MSO_SHAPE.OVAL, cx - dd / 2, cy - dd / 2, dd, dd, line=TEAL, lw=3)


# ---------------------------------------------------------------- Slide 1: title
s = new_slide("Welcome. This short deck introduces the new features in OpenSeizureDetector "
              "version 5.2 and 5.3: the message of the day, finding phones on your network, and pairing "
              "with a QR code or PIN.")
s.shapes.add_picture(f"{REPO}/doc/logo_new_simplified_512.png", Inches(0.8), Inches(1.6),
                     Inches(3.6), Inches(3.6))
label(s, "title", 4.8, 2.0, 8.0, 1.6, "What's new in\nOpenSeizureDetector 5.2 & 5.3", 40,
      DARK, True, PP_ALIGN.LEFT)
label(s, "subtitle", 4.8, 4.0, 8.0, 1.0,
      "Message of the day  \u2022  Network data sources  \u2022  Pairing with QR or PIN", 20,
      "636E72", False, PP_ALIGN.LEFT)

# ---------------------------------------------------------------- Slide 2: at a glance
s = new_slide("Three features to highlight. The message of the day keeps you informed quietly. "
              "Network discovery means no more typing IP addresses. Pairing keeps strangers off your data.")
caption(s, "Three things you will notice", "Quiet news, easier set-up, and a locked door for your data")
cards = [
    (TEAL, "Message of the day", "A small icon tells you when there is an info message or a security notice. No pop-ups, no sounds."),
    (BLUE, "Find your phone", "Network data sources search your Wi-Fi for OSD phones. Pick one by name instead of typing an address."),
    (ORANGE, "Pair with a QR code or PIN", "Only phones you have paired can read the data. QR is the recommended way."),
]
for i, (col, head, body) in enumerate(cards):
    x = 0.8 + i * 4.1
    shape(s, f"card{i}", MSO_SHAPE.ROUNDED_RECTANGLE, x, 2.4, 3.7, 4.3, fill=WHITE, line=col,
          lw=3, rounded=0.08)
    shape(s, f"band{i}", MSO_SHAPE.RECTANGLE, x, 2.4, 3.7, 0.25, fill=col)
    label(s, f"head{i}", x + 0.25, 2.95, 3.2, 1.0, head, 24, col, True)
    label(s, f"body{i}", x + 0.25, 4.0, 3.2, 2.6, body, 18, DARK)

# ---------------------------------------------------------------- MOTD scene
PX = 5.4
PY = 2.1
SX, SY = PX + 0.15, PY + 0.3
s = new_slide("The message of the day. A small icon appears in the system status box on the main screen. "
              "The phone checks about once a day when it is online, and keeps the last copy, so notices can be read offline.",
              morph=False)
caption(s, "Message of the day", "A little icon in the status box tells you when there is news")
phone(s, "ph", PX, PY)
shape(s, "status", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.1, SY + 0.2, 1.85, 0.6, fill=WHITE, rounded=0.2)
label(s, "status_t", SX + 0.15, SY + 0.22, 1.5, 0.55, "System status", 11, DARK, True, PP_ALIGN.LEFT,
      MSO_ANCHOR.MIDDLE)
for i in range(3):
    shape(s, f"l{i}", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.15, SY + 1.2 + i * 0.5, 1.7, 0.22,
          fill=WHITE, rounded=0.5)
mascot(s, "m", 0.9, 4.0)
bubble(s, "bub", 2.3, 2.6, 2.6, 0.9, "Hi! I'm your news")

s = new_slide("When an info message is waiting, the status box shows a blue information icon. "
              "Tap the icon to read it. Nothing pops up.", morph=True)
caption(s, "Info message", "Blue \u2018i\u2019 = an unread message. Tap the icon to read it.")
phone(s, "ph", PX, PY)
shape(s, "status", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.1, SY + 0.2, 1.85, 0.6, fill=WHITE, rounded=0.2)
label(s, "status_t", SX + 0.15, SY + 0.22, 1.5, 0.55, "System status", 11, DARK, True, PP_ALIGN.LEFT,
      MSO_ANCHOR.MIDDLE)
for i in range(3):
    shape(s, f"l{i}", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.15, SY + 1.2 + i * 0.5, 1.7, 0.22,
          fill=WHITE, rounded=0.5)
info_icon(s, "icon", SX + 1.2, SY + 0.28, 0.4)
mascot(s, "m", 0.9, 4.0)
bubble(s, "bub", 2.3, 2.6, 2.6, 0.9, "New info! Tap me")

s = new_slide("A security notice is shown with a warning triangle instead, and it takes priority over an info message. "
              "Please read these, because they are about keeping the app safe.", morph=True)
caption(s, "Security notice", "Orange warning triangle = read this first. It takes priority over info.")
phone(s, "ph", PX, PY)
shape(s, "status", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.1, SY + 0.2, 1.85, 0.6, fill=WHITE, rounded=0.2)
label(s, "status_t", SX + 0.15, SY + 0.22, 1.5, 0.55, "System status", 11, DARK, True, PP_ALIGN.LEFT,
      MSO_ANCHOR.MIDDLE)
for i in range(3):
    shape(s, f"l{i}", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.15, SY + 1.2 + i * 0.5, 1.7, 0.22,
          fill=WHITE, rounded=0.5)
alarm_icon(s, "icon", SX + 1.25, SY + 0.28, 0.4)
card = shape(s, "card", MSO_SHAPE.ROUNDED_RECTANGLE, 8.6, 2.6, 4.2, 2.4, fill=WHITE, line=ORANGE,
             lw=3, rounded=0.08)
write(card, "Security notice\nPlease update the app. Tap the link in the message for details.",
      17, DARK, False, PP_ALIGN.LEFT, MSO_ANCHOR.MIDDLE)
mascot(s, "m", 0.9, 4.0)
bubble(s, "bub", 2.3, 2.6, 2.6, 0.9, "Read this one first!")

s = new_slide("Notices are checked about once a day, and when the main screen opens if the last check was over six hours ago. "
              "They are only shown when the phone is online to fetch them, and the last copy is kept on the phone. "
              "The alarms and alert sounds are not affected.", morph=True)
caption(s, "Quiet, but never missed", "Checked about once a day. Works offline. Never touches the alarms.")
phone(s, "ph", PX, PY)
shape(s, "status", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.1, SY + 0.2, 1.85, 0.6, fill=WHITE, rounded=0.2)
label(s, "status_t", SX + 0.15, SY + 0.22, 1.5, 0.55, "System status", 11, DARK, True, PP_ALIGN.LEFT,
      MSO_ANCHOR.MIDDLE)
for i in range(3):
    shape(s, f"l{i}", MSO_SHAPE.ROUNDED_RECTANGLE, SX + 0.15, SY + 1.2 + i * 0.5, 1.7, 0.22,
          fill=WHITE, rounded=0.5)
info_icon(s, "icon", SX + 1.2, SY + 0.28, 0.4)
mascot(s, "m", 9.9, 4.6, 1.2)
bubble(s, "bub", 8.6, 2.6, 2.6, 0.9, "Ahh, quiet!")

# ---------------------------------------------------------------- Find device scene
TX, RX, PY2 = 1.3, 9.6, 2.1
TSX, TSY = TX + 0.15, PY2 + 0.3
RSX, RSY = RX + 0.15, PY2 + 0.3
TCX, TCY = TSX + 1.05, TSY + 1.9


def find_base(s):
    phone(s, "tp", TX, PY2, LIGHT)
    phone(s, "rp", RX, PY2, "FFFFFF")
    label(s, "tlabel", TSX + 0.1, TSY + 1.0, 1.9, 0.9, "OSD 23108RN04Y", 15, TEAL, True,
          PP_ALIGN.CENTER, MSO_ANCHOR.MIDDLE)
    shape(s, "arr", MSO_SHAPE.RIGHT_ARROW, 4.1, 4.0, 5.1, 0.5, fill=GREY)


s = new_slide("To use a network data source, the receiving phone looks for OSD phones on the Wi-Fi network. "
              "You do not need to type an IP address.", morph=False)
caption(s, "Find a phone on your network", "Set the data source to Network. No IP address to type.")
find_base(s)
waves(s, TCX, TCY, (0.05, 0.05, 0.05))
mascot(s, "m", 5.9, 5.5, 0.9)

s = new_slide("Each OSD phone that is sharing its data announces itself on the local network. "
              "This uses mDNS, a standard way devices advertise services. The receiving phone can then find it by name.",
              morph=True)
caption(s, "Phones announce themselves", "Sharing phones broadcast their name on Wi-Fi (mDNS)")
find_base(s)
waves(s, TCX, TCY, (1.4, 2.4, 3.4))
mascot(s, "m", 5.9, 5.5, 0.9)

s = new_slide("The receiving phone shows a list. Pick the name shown on the transmitting phone.", morph=True)
caption(s, "Tap the phone you want", "Choose the name shown on the transmitting phone, e.g. OSD 23108RN04Y")
find_base(s)
shape(s, "list", MSO_SHAPE.ROUNDED_RECTANGLE, RSX + 0.1, RSY + 0.7, 1.9, 2.4, fill=WHITE, line=GREY,
      lw=1.5, rounded=0.06)
label(s, "lhead", RSX + 0.12, RSY + 0.25, 1.9, 0.45, "Find OSD phone on network", 11, DARK, True)
shape(s, "item", MSO_SHAPE.ROUNDED_RECTANGLE, RSX + 0.2, RSY + 1.2, 1.7, 0.7, fill=ORANGE,
      rounded=0.2)
write(s.shapes[-1], "OSD 23108RN04Y", 12, WHITE, True)
mascot(s, "m", 5.9, 5.5, 0.9)

s = new_slide("Once you choose the phone, the data flows over Wi-Fi. The name is remembered, so it still works "
              "if the phone's IP address changes.", morph=True)
caption(s, "Connected!", "The name is remembered, so it still works if the IP address changes")
find_base(s)
shape(s, "list", MSO_SHAPE.ROUNDED_RECTANGLE, RSX + 0.1, RSY + 0.7, 1.9, 2.4, fill=WHITE, line=GREY,
      lw=1.5, rounded=0.06)
label(s, "lhead", RSX + 0.12, RSY + 0.25, 1.9, 0.45, "Find OSD phone on network", 11, DARK, True)
shape(s, "item", MSO_SHAPE.ROUNDED_RECTANGLE, RSX + 0.2, RSY + 1.2, 1.7, 0.7, fill=GREEN,
      rounded=0.2)
write(s.shapes[-1], "OSD 23108RN04Y", 12, WHITE, True)
for i, x in enumerate((4.3, 6.4, 8.4)):
    shape(s, f"pk{i}", MSO_SHAPE.OVAL, x, 4.05, 0.32, 0.32, fill=ORANGE)
tick(s, "conn", 10.25, 5.0, 0.8)
mascot(s, "m", 5.9, 5.5, 0.9)

# ---------------------------------------------------------------- Lock scene
s = new_slide("Network data sharing is locked by default. Only phones you have paired can read the data. "
              "Anything else on the Wi-Fi gets refused.")
caption(s, "Locked by default", "Require Authentication is on. Only paired phones get in.")
phone(s, "tp", 2.0, 2.1, LIGHT)
label(s, "tlabel", 2.2, 3.4, 2.0, 0.9, "Your data", 16, TEAL, True, PP_ALIGN.CENTER)
shape(s, "lockbody", MSO_SHAPE.ROUNDED_RECTANGLE, 7.0, 3.6, 1.6, 1.4, fill=TEAL, rounded=0.15)
shape(s, "lockhook", MSO_SHAPE.ARC, 7.25, 2.6, 1.1, 1.6, line=TEAL, lw=10)
phone(s, "ip", 9.6, 2.1, "EEEEEE")
label(s, "ilabel", 9.8, 3.4, 2.0, 0.9, "Unknown\nphone", 16, "636E72", True, PP_ALIGN.CENTER)
shape(s, "ix", MSO_SHAPE.MATH_MULTIPLY, 10.0, 4.4, 1.6, 1.6, fill=RED)
mascot(s, "m", 5.6, 5.6, 0.9)

# ---------------------------------------------------------------- QR scene
QX, QY, QS = 1.3, 2.1, 1.6
QSX, QSY = QX + 0.15, QY + 0.3
RQX, RQY = 9.6, 2.1
RSX2, RSY2 = RQX + 0.15, RQY + 0.3


def qr_base(s, t, r):
    phone(s, "tp", QX, QY, LIGHT)
    phone(s, "rp", RQX, RQY, "FFFFFF")
    label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Add a phone", 13, TEAL, True)


s = new_slide("On the transmitting phone, open Settings, then Remote Access, then Add a phone. "
              "The phone shows a QR code. The code is valid for 10 minutes.")
caption(s, "Pair with a QR code (recommended)",
        "Host: Settings \u203a Remote Access \u203a Add a phone. The code lasts 10 minutes.")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Add a phone", 13, TEAL, True)
qr(s, QSX + 0.25, QSY + 0.7, 1.4)
phone(s, "rp", RQX, RQY, "FFFFFF")
shape(s, "btn", MSO_SHAPE.ROUNDED_RECTANGLE, RSX2 + 0.1, RSY2 + 2.4, 1.9, 0.7, fill=BLUE, rounded=0.25)
write(s.shapes[-1], "Scan QR code", 14, WHITE, True)
mascot(s, "m", 5.6, 5.6, 0.9)

s = new_slide("On the receiving phone, choose Scan QR code and point the camera at the code. The secret key is inside "
              "the code. It is never sent over the network.", morph=True)
caption(s, "Scan it", "The secret key is inside the code. It never travels over the network.")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Add a phone", 13, TEAL, True)
phone(s, "rp", RQX, RQY, "FFFFFF")
shape(s, "vf", MSO_SHAPE.RECTANGLE, RSX2 + 0.1, RSY2 + 0.6, 1.9, 2.0, line=ORANGE, lw=4)
qr(s, RSX2 + 0.25, RSY2 + 0.75, 1.4)
mascot(s, "m", 5.6, 5.6, 0.9)

s = new_slide("The receiving phone shows the name and address before pairing. Check they match your transmitter, "
              "then confirm.", morph=True)
caption(s, "Check, then confirm", "Make sure the name and address match your transmitter, then tap Confirm.")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Paired", 13, GREEN, True)
tick(s, "tdone", QSX + 0.5, QSY + 1.3, 1.0)
phone(s, "rp", RQX, RQY, "FFFFFF")
dlg = shape(s, "dlg", MSO_SHAPE.ROUNDED_RECTANGLE, RSX2 + 0.05, RSY2 + 0.5, 2.0, 2.9, fill=WHITE,
            line=DARK, lw=1.5, rounded=0.08)
write(dlg, "Pair with\nOSD 23108RN04Y?\n\n192.168.1.20", 14, DARK, True, PP_ALIGN.CENTER,
      MSO_ANCHOR.MIDDLE)
shape(s, "dok", MSO_SHAPE.ROUNDED_RECTANGLE, RSX2 + 0.25, RSY2 + 2.55, 1.6, 0.5, fill=GREEN, rounded=0.25)
write(s.shapes[-1], "Confirm", 13, WHITE, True)
mascot(s, "m", 5.6, 5.6, 0.9)

# ---------------------------------------------------------------- PIN scene
s = new_slide("PIN pairing is the alternative. On the transmitting phone, open Remote Access, then Connect. "
              "It shows a six-digit PIN for 60 seconds.")
caption(s, "Or pair with a PIN", "Host: Settings \u203a Remote Access \u203a Connect. Valid for 60 seconds.")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Connect", 13, TEAL, True)
label(s, "pin", QSX + 0.05, QSY + 1.0, 1.95, 0.8, "482 913", 28, DARK, True, PP_ALIGN.CENTER,
      MSO_ANCHOR.MIDDLE)
label(s, "timer", QSX + 0.05, QSY + 1.9, 1.95, 0.4, "expires in 60 s", 12, "636E72", False,
      PP_ALIGN.CENTER)
phone(s, "rp", RQX, RQY, "FFFFFF")
label(s, "rlab", RSX2 + 0.05, RSY2 + 0.1, 2.0, 0.4, "Type the PIN", 13, BLUE, True)
for i in range(6):
    shape(s, f"pb{i}", MSO_SHAPE.ROUNDED_RECTANGLE, RSX2 + 0.1 + i * 0.31, RSY2 + 1.2, 0.26, 0.4,
          fill=WHITE, line=DARK, lw=1.5, rounded=0.15)
mascot(s, "m", 5.6, 5.6, 0.9)

s = new_slide("On the receiving phone, choose Authenticate and type the six digits shown on the transmitting phone.",
              morph=True)
caption(s, "Type the code in", "Enter the six digits shown on the transmitting phone")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Connect", 13, TEAL, True)
label(s, "pin", QSX + 0.05, QSY + 1.0, 1.95, 0.8, "482 913", 28, DARK, True, PP_ALIGN.CENTER,
      MSO_ANCHOR.MIDDLE)
label(s, "timer", QSX + 0.05, QSY + 1.9, 1.95, 0.4, "expires in 60 s", 12, "636E72", False,
      PP_ALIGN.CENTER)
phone(s, "rp", RQX, RQY, "FFFFFF")
label(s, "rlab", RSX2 + 0.05, RSY2 + 0.1, 2.0, 0.4, "Type the PIN", 13, BLUE, True)
for i, d in enumerate("482913"):
    shape(s, f"pb{i}", MSO_SHAPE.ROUNDED_RECTANGLE, RSX2 + 0.1 + i * 0.31, RSY2 + 1.2, 0.26, 0.4,
          fill=BLUE, line=DARK, lw=1.5, rounded=0.15)
    write(s.shapes[-1], d, 13, WHITE, True)
mascot(s, "m", 5.6, 5.6, 0.9)

s = new_slide("Once the PIN is accepted, the phones are paired. PIN pairing is quick, but the key is sent over "
              "the Wi-Fi once, without encryption. QR is safer, so use QR where you can.", morph=True)
caption(s, "Paired!", "Quick, but the key is sent once over plain Wi-Fi. Prefer QR where you can.")
phone(s, "tp", QX, QY, LIGHT)
label(s, "tlab", QSX + 0.05, QSY + 0.1, 2.0, 0.4, "Paired", 13, GREEN, True)
tick(s, "tdone", QSX + 0.5, QSY + 1.3, 1.0)
phone(s, "rp", RQX, RQY, "FFFFFF")
label(s, "rlab", RSX2 + 0.05, RSY2 + 0.1, 2.0, 0.4, "Paired", 13, GREEN, True)
tick(s, "pdone", RSX2 + 0.5, RSY2 + 1.3, 1.0)
mascot(s, "m", 5.6, 5.6, 0.9)

# ---------------------------------------------------------------- Tips
s = new_slide("QR is the recommended method. PIN is the fallback for existing workflows. "
              "You can remove any paired phone at any time from the paired devices list.")
caption(s, "Which way should you pair?", "QR is recommended. PIN is there for existing setups.")
for i, (col, head, pts) in enumerate([
    (GREEN, "QR code (recommended)", [
        "\u2713  The secret key never crosses the network",
        "\u2713  Valid for 10 minutes",
        "\u2713  You confirm the name and address first"]),
    (ORANGE, "PIN (fallback)", [
        "!  The key is sent once over plain Wi-Fi",
        "\u2713  No camera needed",
        "!  Use only on a network you trust"]),
]):
    x = 0.8 + i * 6.1
    shape(s, f"tcard{i}", MSO_SHAPE.ROUNDED_RECTANGLE, x, 2.2, 5.7, 3.4, fill=WHITE, line=col, lw=3,
          rounded=0.06)
    label(s, f"thead{i}", x + 0.3, 2.45, 5.1, 0.7, head, 26, col, True)
    label(s, f"tbody{i}", x + 0.3, 3.3, 5.1, 2.2, "\n".join(pts), 19, DARK)
label(s, "remove", 0.8, 6.0, 11.8, 0.6,
      "Changed your mind? Remove any paired phone at Settings \u203a Remote Access \u203a Paired devices.",
      17, "636E72", False, PP_ALIGN.CENTER)

# ---------------------------------------------------------------- Recap
s = new_slide("To recap: the message of the day is in the status box. Network data sources are found by name. "
              "Pair with QR, or PIN as a fallback. Thanks for watching.")
caption(s, "Where to find it", "A quick guide to the new features")
recap = [
    (TEAL, "Message of the day", "Icon in the System status box on the main screen. Tap it to read."),
    (BLUE, "Find a phone", "Settings \u203a Data Source \u203a Network. Choose Find OSD phone on network."),
    (ORANGE, "Pair", "Host: Settings \u203a Remote Access. Receiver: Settings \u203a Data Source \u203a Pair with server."),
]
for i, (col, head, body) in enumerate(recap):
    x = 0.8 + i * 4.1
    shape(s, f"rcard{i}", MSO_SHAPE.ROUNDED_RECTANGLE, x, 2.2, 3.7, 3.6, fill=WHITE, line=col, lw=3,
          rounded=0.08)
    shape(s, f"rband{i}", MSO_SHAPE.RECTANGLE, x, 2.2, 3.7, 0.25, fill=col)
    label(s, f"rhead{i}", x + 0.25, 2.7, 3.2, 0.9, head, 23, col, True)
    label(s, f"rbody{i}", x + 0.25, 3.6, 3.2, 2.2, body, 17, DARK)
label(s, "docs", 0.8, 6.2, 11.8, 0.6,
      "Full details: doc/NetworkDatasourcePairing.md  \u2022  openseizuredetector.org.uk", 16,
      "636E72", False, PP_ALIGN.CENTER)

prs.save(OUT)
print("saved", OUT, "slides:", len(prs.slides))
