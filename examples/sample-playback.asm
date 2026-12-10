# Put your own 16-bit PCM WAVs in the samples folder next to this file.
# Name them hihat.wav and 808.wav, or change the strings below.
.data
hat_path:  .asciiz "samples/hihat.wav"
bass_path: .asciiz "samples/808.wav"

.text
.globl main
main:
    loadsample 0, hat_path
    loadsample 1, bass_path
    tempo 120

    hit 1
    hit 0                  # Bass and hat start at the same cue.
    rest eighth            # 250 ms at 120 BPM.

    hit 1                  # Overlaps the first bass if its WAV is longer than 250 ms.
    hit 0
    rest eighth
    hit 0
    rest eighth
    hit 0                  # The last hits can finish after exit.

    li $v0, 10
    syscall
