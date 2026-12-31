# Feldman Launcher cards for Webtop updates

Requested by the user on 30 December 2026 (from the Feldman Launcher thread). When the Webtop app posts a notification, Scholix works out what it was about and shows it as a Feldman Launcher card:

- a new or changed grade: its grade in that test;
- a changed schedule: the new day;
- a new attendance event;
- a new message: its subject and sender (added the same day, with the listener below);
- new or updated homework: its subject, instructions, due date and teacher (opens the Webtop homework detail page directly).

Scholix never posts a notification of its own for this.

## Flow

1. **The notification.** `WebtopListener` is Scholix's own notification listener. It ignores every app but `com.smartschool.webtop`, and works once Scholix has notification access. Each Webtop notification starts one look, and the look knows what it says (`WebtopNote`):
   - message: title `<name>, נושא: <subject>`, text `הודעה חדשה מאת <sender>`;
   - grade: `נרשם לך ציון ב<test> ב<subject> בתאריך <dd/MM/yyyy>`;
   - attendance / lesson event: title `<name>, נרשם לך <type> ב<subject> ב-<dd/MM/yyyy> בשיעור <n> ...`, text `נרשם לך אירוע שיעור חדש: <type>`;
   - homework: title `<name>, שיעורי בית חדשים ב<subject>: <snippet> · להגשה <day> <dd/MM>`, text `שיעורי בית חדשים`.

   A message, grade or attendance event it names becomes a card even on the first look, or when Webtop's notification arrives after Scholix already saved that event in its snapshot. Once the launcher answers `ok` or `dismissed` for that card, Scholix clears the notification (and if a saved card already answers a newly posted notification, `WebtopListener` clears it immediately). Schedule notifications are matched by schedule topic words (excluding lesson-event attendance alerts) and the day when given. A notification that matches no card stays where it is.

   **Without notification access**, the launcher's hint does the same job and nothing is cleared: Feldman Launcher sees a notification from `com.smartschool.webtop` (Webtop's Android app, checked in [webtop-sign-in.md](webtop-sign-in.md)). It sends the explicit broadcast `com.feldman.launcher.action.REFRESH_CONTEXT_CARDS` to `LauncherRefreshReceiver`. The receiver is exported and declares `com.feldman.launcher.watch_notifications` in its meta-data. The extras are `launcher_package`, `reason` (`notification`, `startup`, `unlock` or `approval`) and `notification_package`. The notification's text is never passed.
2. **Treat it as a hint.** Any app can send the broadcast, so the receiver ignores it unless all of these hold:
   - `launcher_package` is `com.feldman.launcher`;
   - the card provider `com.feldman.launcher.context_suggestions` resolves to that package.

   The receiver replies with nothing. Then it acts on `reason`:
   - `notification` starts one look (`WebtopMoments.requestCheck`). This uses expedited WorkManager (Android 12+), needs a network, runs at most once a minute, and folds a burst of notifications into one look.
   - Any other reason only republishes the saved cards.
3. **The look** (`WebtopMoments.check`). For every Webtop account, Scholix fetches:
   - grades;
   - today's and tomorrow's updated schedule (tomorrow only within the same Webtop week, Sunday to Friday);
   - the current semester's attendance;
   - the first page of the inbox. Only the list: opening a message tells its sender it was read. New means unread and above every message seen before.

   It compares them with the copy saved in `launcher_moments` (`MomentDiff`):
   - **First success** of a part only saves a baseline.
   - **Error result** of a part (`login_failed`, `server_unreachable`, ...) keeps the saved copy. It is never read as "everything was removed".
   - **Grades** have no id. Rows are matched by subject + test name + date, and values within such a group are compared as a multiset, so two tests sharing a name stay apart.
   - **Lessons** are matched by hour. Cancelled and vanished lessons are `removed`.
   - **Webtop can notify before its API has the change.** If a notification look finds nothing, it looks again twice, 3 minutes apart. A notification that arrives during a look queues one more look.
4. **The cards** (`MomentCards`, `LauncherCards`) are published with the `publish_card` call:

   | Change | Title | Content |
   |---|---|---|
   | One grade | The subject | `value` = grade, `value_label` = test, the old grade in `was` |
   | Several grades | "3 new grades" | One card, a row per test |
   | Schedule | "Today's / Tomorrow's schedule changed" | The whole new day in the schedule page's subject colours and icons, changes marked, the same lesson twice in a row as one |
   | One or two messages | The subject | One card each: sender, time, whether it has files. Opens that message |
   | More messages | "3 new messages" | One card, a row per message |
   | Attendance | The event type | One card per event; three or more become one card |

   Every card has these settings:
   - `live` is on.
   - `public_title` never contains the grade.
   - Grade and attendance cards close when opened. Schedule cards stay until the end of their day.
   - Cards expire after at most 24 hours.
   - Opening a card goes to the Grades, Schedule (that day) or Attendance page of its account (`CardLinks`).

   Scholix keeps the last 5 cards and publishes them again on the launcher's refresh. A `dismissed` answer drops the card. If the launcher is missing or answers `not_approved`, Scholix stays quiet.

`GradeMonitorWorker` no longer calls `cancelAll()`. It only deletes its old grade channel, so Webtop message alerts stay.

## Testing (debug builds only)

`DebugMomentsReceiver` exists only in the debug source set. It is protected by `android.permission.DUMP`, so only `adb shell` can send it. It changes the demo account's invented data and runs the same look-and-publish code:

```sh
adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change reset       # adds Demo if missing, saves a baseline
adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change grades      # one card: 2 grades (a new 92, Hebrew 94 → 97)
adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change schedule    # tomorrow (today on Fridays): lesson 2 cancelled, lesson 3 replaced
adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change attendance  # one new late arrival
adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change republish
```

- The result line lists each card and the launcher's answer.
- Changes add up. Send `reset` to start again.
- In debug builds, a real launcher hint also looks at the demo account.
- Unit tests: `MomentDiffTest`.
