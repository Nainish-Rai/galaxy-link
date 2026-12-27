# `share`, for `app`, `photos` and `panel`

Provide `ns.Rt`, `share.Kit` and `share.Disk` (bundle `share.Mac`). Main thread only. Paths are plain strings.

```
start(downloads: str)                 // "" is the user's Downloads. Call once.
stop()  clear()
configure(enabled: bool, medium: str)
documents_enabled(on: bool)           // the phone's `handoff` capability
set_route(name: str)                  // the route's display name, shown in Finder confirmations
receive(line: [u8])                   // dropStart, dropChunk, dropEnd, dropAck, dropCancel
rows() -> Vec<state.Row>   act(id: u64)   status() -> Vec<(str, str)>

available() -> bool
can_enqueue(paths: Vec<str>) -> bool
send_files(paths: Vec<str>) -> bool   send_document(path: str) -> bool
choose_files(document: bool)          // open panel
attach(button: ns.Obj)                // accepts files and links dragged onto the status item
services() -> Option<ns.Obj>          // for NSApp.setServicesProvider:, owned by share, after start
photo_refused()                       // app could not start the photo asked for by event 8
last_file() -> Option<(str, bool)>    // path, and whether it came as a document
reveal(path: str)                     // show in Finder

expect_photo(id: str, folder: str, deadline_ms: u64, done: std.ffi.CFn<fn(u64) -> ()>) -> bool
                                      // folder "" is Downloads/Galaxy Link; the deadline is wall-clock ms
photo_result(ctx: u64) -> Option<PhotoDone>   // call once inside `done`; PhotoDone { id, path }, path "" if it failed
receiving_photo(id: str) -> bool   cancel_photo(id: str, notify: bool)
```

`done` runs before event 1 for the same file. Never call in while holding your own state borrow:
`done`, `gl_app_send`, `gl_app_changed` and `gl_app_event` are called synchronously.
