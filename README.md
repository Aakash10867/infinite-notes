# Infinite Notes

A handwriting app for S Pen tablets with a page you can zoom into forever.

- `core/` – exact coordinates, camera, markers and eraser. No Android code, fully unit tested.
- `PageView` – pen, fingers, undo and drawing.
- `Store` – saves every change to the tablet as it happens.

Every push builds `InfiniteNotes.apk` and drives the app on an emulated tablet with a pretend S Pen.
