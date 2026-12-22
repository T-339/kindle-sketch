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
| `REFUSE <reason>` | Not accepted, then closed |
| `STATE <pending\|paused\|drawing\|blocked> <detail>` | What touches do now |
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

## Discovery

The tablet broadcasts `ASDB? 1` on UDP port 50516. The PC answers
`ASDB! 1 <tcpPort> <pcName>` to the sender.
