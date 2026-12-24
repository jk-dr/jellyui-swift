# Monarth server: our own admin dashboard (2026-12-25)

You work on the Monarth (JellyUI) server plugin and its web app. The owner wants Monarth's own dashboard in place of Jellyfin's, for administrators only. The iPhone app already has its half (Settings › Server): it uses Jellyfin's normal admin endpoints, and three new Monarth ones described in part A. Until those exist the app hides the parts that need them.

**How to work through it**
- Check what exists first. Keep every existing endpoint working, and add new ones under both `/JellyUI/…` and `/Monarth/…`.
- Do part A first: it is small, and the app shows it as soon as it answers. Then part B, the web dashboard.
- Every endpoint here must check on the server that the caller is an administrator, and answer 403 otherwise. Hiding a button is not enough.
- Never return API keys, tokens, passwords or indexer addresses. Say only whether one is set.
- Leave Jellyfin's own dashboard reachable by its address, as a way back in if ours breaks.
- Don't restart the server while someone is watching without asking the owner.
- When you finish, reply with: what you did, what already existed, what you skipped and why, what you tested and what you didn't.

---

# A. Three endpoints for the app and the web

## 1. `GET /JellyUI/Admin/Health`

The app asks every 5 seconds while the page is open, so answer from values sampled in the background, not measured per call.

```json
{
  "cpu": 23.4,
  "memoryUsed": 9100000000,
  "memoryTotal": 32000000000,
  "uptimeSeconds": 86400,
  "disks": [{ "name": "D: Films", "free": 412000000000, "total": 4000000000000 }]
}
```

- `cpu`: the whole computer, 0 to 100. Memory and disks in bytes. Leave out anything you can't read; the app skips it.
- `disks`: only drives that hold a library or Jellyfin's own data, each once.

## 2. `GET /JellyUI/Admin/Settings` and `POST /JellyUI/Admin/Settings`

Monarth's own settings, described by the server, so a new setting appears in the app and on the web without changing either.

```json
{
  "sections": [
    {
      "title": "Requests",
      "note": "Who can ask for films and shows.",
      "fields": [
        { "key": "requests.enabled", "label": "Allow requests", "type": "toggle", "value": true },
        { "key": "requests.weekly", "label": "Most per week", "type": "number", "value": 5, "min": 1, "max": 50, "step": 1, "unit": "" },
        { "key": "requests.quality", "label": "Quality", "type": "choice", "value": "1080", "options": [{ "value": "1080", "label": "1080p" }] },
        { "key": "discover.title", "label": "Row title", "type": "text", "value": "Trending" },
        { "key": "version", "label": "Plugin version", "type": "info", "value": "2.1" },
        { "key": "discover.rebuild", "label": "Rebuild Discover", "type": "action", "confirm": "It takes a few minutes." }
      ]
    }
  ]
}
```

- `type` is one of `toggle` (true/false), `number`, `choice` (values are strings), `text`, `info` (read only), `action` (a button). The app shows any other type as read-only text.
- `POST` takes only what changed, `{"requests.weekly": 6}`. Check the key and the value, save, apply without a restart where possible, answer 200. Answer 400 for anything unknown or out of range and change nothing.
- Labels are short, plain English. No secrets: a key that is set is `info` with the value "Set".

Offer the settings that really exist in the plugin. The likely ones: requests (on or off, limits, automatic approval, quality), Discover (which rows, how often it refreshes), songs from outside the library (on or off, how many are fetched ahead), on-demand films, scrubbing previews (on or off, hours they may be made in), lyrics. Don't invent a setting that does nothing; list what you left out.

## 3. `POST /JellyUI/Admin/Action/{key}`

Runs an `action` field. Answer 200 once it has started, 404 for an unknown key, 409 if it is already running.

---

# B. The dashboard in the web app

At `/dashboard` inside the Monarth web app, linked from Settings for administrators. Same dark look, fonts, pink and card style as the rest of the web app. It must work on phones too.

| Page | What it shows and does | From |
|---|---|---|
| Overview | Name, version, waiting for a restart; counts; who is watching now, with pause, stop and message; Health; restart | `/System/Info`, `/Items/Counts`, `/Sessions`, part A |
| Users | List with last seen; add, turn off, delete; permissions; which libraries; new password | `/Users`, `/Users/{id}/Policy`, `/Users/New` |
| Libraries | Folders, scan one or all with progress; add and remove a library or folder | `/Library/VirtualFolders`, `/Items/{id}/Refresh` |
| Requests | Waiting, approve, decline | The existing requests endpoints |
| Tasks | Run, stop, progress, last result, schedule | `/ScheduledTasks` |
| Playback | Hardware conversion, quality limits | Jellyfin's `encoding` configuration |
| Plugins | Installed, updates, turn on or off | `/Plugins` |
| Activity and logs | Newest first, only problems, search | `/System/ActivityLog/Entries`, `/System/Logs` |
| Monarth | Drawn from part A's Settings | Part A |

Rules:
- Changing a user's policy or a server configuration: read it, change the one value, send the whole object back. Jellyfin resets whatever is missing.
- The signed-in administrator can't delete, turn off or remove admin rights from their own account.
- When "all libraries" is turned off for a user, start with every library ticked, not none.
- Ask before anything that cuts people off or can't be undone (restart, stop, delete a user, remove a library), and name what is affected.
- If a change fails, put the control back and say why.
- Poll who is watching and Health every 5 seconds only while the page is visible.

# C. Test before you reply

- A normal user gets 403 from all three endpoints, and can't open `/dashboard`.
- A setting changed on the web shows in `GET /JellyUI/Admin/Settings`, and the other way round.
- An out-of-range value and an unknown key are both refused, and nothing changes.
- Try user changes on a temporary account, not a real one.
