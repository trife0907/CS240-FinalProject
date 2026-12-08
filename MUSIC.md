# Music pseudo-instructions

These pseudo-instructions play MIDI notes through MARS's MIDI syscalls.

| Pseudo-op | What it does |
|---|---|
| `instrument i` | Sets the MIDI instrument (0-127) in `$a2`. Later `note`/`play` calls use it. |
| `volume v` | Sets the MIDI volume (0-127) in `$a3`. Later `note`/`play` calls use it. |
| `note p,d` | Plays pitch `p` for `d` ms with the current instrument and volume, and waits until it ends (syscall 33). |
| `note p,d,i,v` | Same as above, but sets instrument `i` and volume `v` too. |
| `play p,d` | Starts pitch `p` for `d` ms and continues immediately, without waiting (syscall 31). |
| `rest d` | Pauses for `d` ms (syscall 32). |

## Timing

All notes go to one MIDI synthesizer that stays open, and each note is scheduled on the synthesizer's own clock, so fast note sequences play evenly with no gaps.

- Each `note` and `rest` starts exactly when the previous `note` or `rest` ends, so timing does not drift over a long song.
- A `note` returns to your program about 50 ms before it ends, so the next note is ready in time.
- A `play` also starts when the previous `note` or `rest` ends, together with the `note` that follows it, so `play C4,500` then `note E4,500` sounds as a chord.
- When the program exits, the last `note` or `rest` is allowed to finish.
- If a `play` note is still sounding, starting the same pitch again can cut the new note short.

## Pitch

The pitch `p` can be a number from 0 to 127 or a note name.

A note name is a letter `A`-`G` (either case), then an optional `s` (sharp) or `b` (flat), then an octave from 0 to 9.

- `C4` = 60 (middle C), `A4` = 69, `Fs3` = 54, `Bb2` = 46
- pitch = (octave + 1) * 12 + offset, where C=0, D=2, E=4, F=5, G=7, A=9, B=11; `s` adds 1 and `b` subtracts 1
- Sharps are written `s`, not `#`, because `#` starts a comment in MARS.
- The highest named note is `G9` (127). Pitches below `C0` (12) can only be written as numbers.
- A name defined with `.eqv` can also be used as a pitch, for example `.eqv MIDDLE 60` then `note MIDDLE,500`.

Note names only work in the pitch operand of `note` and `play`. Duration, instrument and volume must be numbers.

A bad note name stops assembly with a clear error, for example:

```
Invalid note name "Gs9": MIDI pitch 128 is above 127 (highest named note is G9)
```

The 0-127 limit comes from MIDI itself. MARS's MIDI syscalls replace an out-of-range pitch with 60.

## Example

```
.text
	instrument 0        # piano
	volume 100
	note C4,400
	note E4,400
	note G4,400
	note Bb4,400,40,90  # violin, a little quieter
	play Fs3,800        # no wait
	rest 800
	li $v0,10
	syscall
```
