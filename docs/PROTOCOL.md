# Tablet <-> PC protocol, version 1

TCP, port 50515. The PC listens and the tablet connects. Messages are ASCII
lines ending in `\n`, at most 512 bytes, fields separated by one space.
Free text is percent-encoded.

## Tablet to PC

| Message | Meaning |
|---|---|
| `HELLO 1 <deviceId> <widthPx> <heightPx> <name>` | First line, always |
| `D <seq> <stroke> <ms> <x> <y> <pressure>` | Finger down: a new stroke starts |
| `M <seq> <stroke> <ms> <x> <y> <pressure>` | Finger moved |
| `U <seq> <stroke> <ms> <x> <y> <pressure>` | Finger lifted: the stroke is over |
| `C <seq> <stroke> <ms>` | Stroke cancelled (app left, Android took the touch) |
| `H <seq> <ms> <x> <y>` | Move the cursor without a button |
| `K <seq> <ms> <x> <y>` | Click |
| `Z <seq> <ms> <x> <y> <scale>` | Two fingers. 10000 begins a pinch at that point; after that, how much the distance grew since the last `Z`, times 10000. Only if `CAN` says `zoom` |
| `G <seq> <ms> <x> <y> <start\|move\|end>` | Two fingers take hold of the page, move it and let go. Only if `CAN` says `pan` |
| `V <seq> <ms> <page\|window>` | What the surface stands for from now on |
| `P <seq> <ms> <strokesStarted> <strokesEnded>` | Heartbeat, every 400 ms |
| `BYE` | Tablet is closing the connection on purpose |

* `seq` starts at 1 on each connection and rises by exactly 1 per message.
* `stroke` rises by 1 per stroke and is never reused on a connection.
* `x` and `y` are 0..1 across the tablet's drawing surface.
* `pressure` is what Android reported. The K011 may only report a constant.

## PC to tablet

| Message | Meaning |
|---|---|
| `WELCOME 1 <pcName>` | Accepted |
| `CAN <token> move picture zoom pan` | This PC knows `H`, `K`, `V` and the picture. The tablet must not use them without it |
| `REFUSE <reason>` | Not accepted, then closed |
| `STATE <pending\|paused\|drawing\|blocked> <detail>` | What touches do now. With `drawing`, the detail is a remark that can be shown |
| `AREA <left> <top> <right> <bottom>` | Part of the tablet that is in use, 0..1 |
| `A <seq>` | Answer to heartbeat `seq` (gives the round-trip time) |

## Rules that keep strokes apart

1. Only `D` can press the mouse button. An `M` never can.
2. `U`, `C`, `BYE`, a lost connection, a bad line, a gap in `seq`, an error or
   Stop all release it.
3. A stroke that was released for any of those reasons is dead. Later `M`s for
   it are ignored; drawing resumes at the next `D`.
4. A `D` while a stroke is still down releases the old stroke first.
5. No message of any kind for 1.2 s releases the button. After 5 s the
   connection is closed.
6. Between a release and the next press the PC waits at least 12 ms, so that
   programs which only check the button now and then still see the gap.

## The picture

After `CAN` the tablet may open a second TCP connection to the same port and
send `PICTURE 1 <token>\n`. The token is new for every main connection, and the
PC also checks the address. The connection ends with the main one.

The PC then sends pictures (numbers are big-endian):

| Field | Type |
|---|---|
| kind: 0 changes, 1 a new picture follows, 2 nothing to show | u8 |
| number | u32 |
| width, height in pixels | u16 x 2 |
| place on the surface: left, top, right, bottom, 0..1 | f32 x 4 |
| PC cursor in the picture, or -1 | i16 x 2 |
| tablet time stamp of the last touch that is in the picture | i64 |
| number of pieces | u16 |

and for each piece `x y width height` (u16 x 4), the size (u32) and that many
bytes of zlib data: 565 pixels, low byte first, row by row.

The tablet answers every picture with `<number>\n` once it is on show. At most
two are unanswered, so the delay cannot build up. Pictures are only sent while
drawing is started, and only to a tablet that was allowed.

## Discovery

The tablet broadcasts `ASDB? 1` on UDP port 50516. The PC answers
`ASDB! 1 <tcpPort> <pcName>` to the sender.
