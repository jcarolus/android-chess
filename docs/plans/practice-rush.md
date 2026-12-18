# Practice rush implementation plan

Add a stopwatch start tile to Practice. A rush lasts five minutes from the first
playable position or until three incorrect legal moves. Use the existing position
index and Next behavior: start at the current position, advance after a solve or
the first two mistakes, and finish early when the collection ends.

1. Add a pure rush state model for the deadline, solved count, mistakes and finish
   reason. Test expiry boundaries, mistakes, collection completion and restoration.
2. Extend MateCollection with optional score isolation and exact position snapshots
   (PGN tree, selected path and turn-flow state). Keep ordinary practice behavior.
   Rush saves index progress but never changes ordinary played/solved totals.
3. Add the start tile, stopwatch vector, countdown bar, readable time, score and
   mistakes. Show the personal best on the tile, and a one-based “x of y” above
   piece descriptions in both modes. Keep sound and speech controls.
4. Integrate the rush lifecycle in PracticeActivity: prevent all move inputs during
   transitions/after expiry, automatically advance after feedback, and retain the
   exact board and monotonic deadline across backgrounding and Android recreation.
   Time includes engine replies, later preparation and background time.
5. Show a result dialog on timeout, three mistakes or collection completion. Store
   a completed-run personal best in preferences. Dismissing returns to the mode
   choices with an empty board. Back confirms abandonment without recording a
   best; collection-changing actions are unavailable during a rush.
6. Run targeted pure logic tests, compilation and the repository lint script.
   Manually verify portrait/landscape, TalkBack/speech, transitions, timeout,
   collection exhaustion, rotation and process recreation on an Android device.

Speech transitions wait for the app's queued utterances. For screen-reader-owned
speech, use Android's recommended accessibility timeout; the platform exposes no
TalkBack utterance-completion callback to this app.

Practice opens with an empty board and two start tiles: “Just practice, no rush”
with the percentage icon, followed by the rush tile. No collection position or
Engine session is loaded until a mode is selected. Both tiles then disappear;
ordinary practice shows retry, next and percentage controls, while rush shows its
countdown and status. Sound, speech and the collection menu remain available on
the entry screen. An empty collection retains its import/restore flow.

Back from ordinary practice returns to the choices; Back from the choices exits.
Ordinary practice also returns to the choices after backgrounding or recreation,
retaining saved scores and collection progress. Rush alone restores the active
run and timer. Completing or abandoning rush returns to the choices.
