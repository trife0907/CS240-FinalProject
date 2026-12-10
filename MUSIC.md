# Music pseudo-instructions

These pseudo-instructions play MIDI notes and WAV samples through MARS.

| Pseudo-op | What it does |
|---|---|
| `instrument i` | Sets the MIDI instrument (0-127) in `$a2`. Later `note`/`play` calls use it. |
| `volume v` | Sets the MIDI volume (0-127) in `$a3`. Later `note`/`play` calls use it. |
| `tempo BPM` | Sets the tempo for later named durations. Use a whole number from 1 to 65535. The default is 120 BPM. |
| `note p,d` | Plays pitch `p` for duration `d` with the current instrument and volume, and waits until it ends (syscall 33). |
| `note p,d,i,v` | Same as above, but sets instrument `i` and volume `v` too. |
| `play p,d` | Starts pitch `p` for duration `d` and continues immediately, without waiting (syscall 31). |
| `rest d` | Pauses for duration `d` (syscall 32). |
| `loadsample slot,path_label` | Loads the WAV at the path stored in a `.asciiz` label into slot 0–15 (syscall 61). |
| `hit slot` | Schedules a loaded sample and continues immediately (syscall 62). |

## Tempo and durations

Use a number for milliseconds or a rhythm name for a duration measured in beats. One beat is a quarter note and lasts `60,000 / BPM` milliseconds. MARS rounds named durations to the nearest millisecond. Rhythm names are case-insensitive.

| Duration | Beats | At 120 BPM | At 60 BPM |
|---|---:|---:|---:|
| `eighth` | ½ | 250 ms | 500 ms |
| `quarter` | 1 | 500 ms | 1,000 ms |
| `half` | 2 | 1,000 ms | 2,000 ms |
| `whole` | 4 | 2,000 ms | 4,000 ms |

`tempo` takes effect when the program executes it. A branch can skip a tempo change, and a loop can change the tempo each time through. A `play` note keeps the duration it was given when it started. A numeric duration such as `rest 250` always lasts 250 ms. The `tempo` pseudo-instruction uses `$a0` and `$v0` for its syscall.

Reset and Restart restore 120 BPM before running the program again. Preview and Seek execute the program from the beginning, so they apply tempo changes in the same order as playback. Pause and resume keep the current tempo.

## Timing

All notes go to one MIDI synthesizer that stays open, and each note is scheduled on the synthesizer's own clock, so fast note sequences play evenly with no gaps.

- Each `note` and `rest` starts exactly when the previous `note` or `rest` ends, so timing does not drift over a long song.
- A `note` returns to your program about 50 ms before it ends, so the next note is ready in time.
- A `play` also starts when the previous `note` or `rest` ends, together with the `note` that follows it, so `play C4,500` then `note E4,500` sounds as a chord.
- When the program exits, the last `note` or `rest` is allowed to finish.
- Stop or Pause silences the music at once.
- A note that starts while the same pitch is still sounding (for example from a `play`) goes on another MIDI channel, so the earlier note's end does not cut it short. Up to 15 notes of one pitch can overlap this way; channel 10 (percussion) is not used.

## WAV samples

Use **16-bit signed PCM WAV**, mono or stereo, up to 10 seconds and 4 MiB of PCM data per sample. Playback uses the recorded sample rate and level. `instrument`, `volume`, and `tempo` still apply to their respective MIDI or rhythmic operations.

Store the path in a `.asciiz` string. For a path such as `samples/hihat.wav`, put the WAV in a `samples` folder next to the assembly file that contains the `loadsample` instruction. Absolute paths also work. Use forward slashes in the assembly string on Windows.

`loadsample` reads the audio into a slot. Loading the same slot again replaces its contents for future hits. `hit` reuses that audio, and each trigger can overlap earlier hits, including hits from the same slot. There can be up to 32 pending or sounding hits, subject to the audio device's available lines.

Both commands leave the song position unchanged. Consecutive hits and `play` commands share the same musical cue. Use `rest` or `note` to move to the next cue. MIDI and WAV output use separate Java Sound devices, so their audible alignment can vary slightly by setup.

Stop and Pause cancel pending hits and silence playing samples. Reset clears the slots, so the program loads them again on the next run. Samples already triggered can finish after the program exits normally. Music Timeline previews are silent and include sample tails in the total time. When you seek into a sample, playback starts from that point in its recording. The timeline continues to draw only MIDI notes and rests.

## Pitch

The pitch `p` can be a number from 0 to 127 or a note name.

A note name is a letter `A`-`G` (either case), then an optional `s` (sharp) or `b` (flat), then an octave from 0 to 9.

- `C4` = 60 (middle C), `A4` = 69, `Fs3` = 54, `Bb2` = 46
- pitch = (octave + 1) * 12 + offset, where C=0, D=2, E=4, F=5, G=7, A=9, B=11; `s` adds 1 and `b` subtracts 1
- Sharps are written `s`, not `#`, because `#` starts a comment in MARS.
- The highest named note is `G9` (127). Pitches below `C0` (12) can only be written as numbers.
- A name defined with `.eqv` can also be used as a pitch, for example `.eqv MIDDLE 60` then `note MIDDLE,500`.

Note names work in the pitch operand of `note` and `play`. Instrument and volume use numbers.

A bad note name stops assembly with a clear error, for example:

```
Invalid note name "Gs9": MIDI pitch 128 is above 127 (highest named note is G9)
```

The 0-127 limit comes from MIDI itself. MARS's MIDI syscalls replace an out-of-range pitch with 60.

## Music Timeline tool

**Tools > Music Timeline** shows the music as a piano roll, before and while your program plays it.

- Each row is a pitch (labelled on the left, with `C` rows marked) and each bar is a note, colored by instrument. Notes from `play` overlap the notes around them, so chords stack up.
- Rests from `rest` appear in the lane at the top, and silent gaps show as empty space.
- **Preview:** each time you assemble (and when the tool opens on an assembled program), the program is run silently at full speed and the whole song is drawn in dim colors. Notes light up as they play. Output syscalls are skipped during the preview; it stops early, keeping the notes found so far, at a syscall that reads input, after about 3 seconds or 5 million instructions, or at a runtime error. It needs delayed branching turned off. MARS's Reset runs afterwards to put the program back, so "Reset: reset completed" appears in Run I/O.
- **Play/Pause** runs the program, pauses it, or runs it again from the start once it has finished. **Restart** runs it again from the start. These do the same as the Run menu's Go, Pause and Reset.
- Pause or Stop silences the music at once and freezes the playhead where it stopped. When you resume, playback picks up at the next note or rest, so the rest of a note cut off by Pause is skipped.
- **Seek:** click or drag on the timeline to play from that point. The program restarts and runs silently, at the run speed set in MARS, until the music reaches that point, then plays from there. A note or `play` chord that is sounding at that point plays for the rest of its length.
- The red playhead follows what is sounding now. With **Follow playhead** checked, the view scrolls to keep it in sight while the program runs. When it is paused or stopped, or with the box unchecked, you can scroll freely.
- The slider zooms in and out. The time shown at the bottom right is the playhead position and the total length.
- Played notes clear each time the program runs from its first instruction. **Reset** in the tool stops the program and puts it back at its start, so Play starts the song from the beginning, then clears the played notes and previews the song again. The tool connects on its own when opened; **Disconnect from MIPS** stops it.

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
