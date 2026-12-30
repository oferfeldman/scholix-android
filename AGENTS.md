# Scholix workflow

Always commit and push completed changes before handing work back to the user, unless the user explicitly instructs otherwise. Include the relevant source, tests, and documentation; keep temporary artifacts and credentials local.

## Product UX

Keep connected school providers such as Webtop and Mashov, university providers such as Open University, and other platforms accessible through the original main pages.

The user removed the course-first Home on 13 November 2026. Open Grades when supported by the selected provider, otherwise its first supported page (or Tiktek). Omit Home from navigation and return from a course to its provider's main page. Keep the course switcher and each page's distinct icon. Preview proposed Android designs with the app's actual Compose/Motion components, fonts, colors, shapes, and provider data.

Use one Grades-style picker for providers and courses. Only accounts with two or more courses get a provider folder; single courses appear directly. Do not add an All courses/main courses option. Course pages keep a single header and distinct section icons; avoid dashboard sections and resume cards.

Order OpenU courses as current, upcoming, then completed. Within each group, sort by semester: nearest first for upcoming courses, newest first for current and completed courses. Show available final and exam grades in the picker, or the available assessment average when no final grade exists. Derive course navigation from the selected route before content finishes loading.
On 22 November 2026 the user reported that a course order set in Settings was undone. An order the user sets in Settings is kept exactly, in Settings and in the picker, and replaces the default order above for that account; courses they never placed follow in the default order.
Switching provider accounts opens the selected course's Overview when supported; switching courses within one provider keeps the current supported section.
OpenU uses one Grades page for grades and all assignments, including ungraded work; assignment rows open their details. Do not show a separate OpenU Assignments navigation item.

Assignment details use the compact rounded Open fstudy and Upload files buttons with a 2 dp gap. Read the real assignment/submission details and display populated sections inline; omit empty sections. Their file and detail rows carry a Motion symbol on a Material shape (user request, 22 November 2026).

Also from 22 November 2026: OpenU Grades shows the saved rows at once and updates them in place, returning to Grades from a grade's own page does not reload it, an assignment without a grade shows no grade text, and a page with the course drop-down keeps it while it slides back into view.

On 18 November 2026 the user asked for navigation as easy as Scholix was before the Feldman Hub additions. The bar keeps every main page that any connected account supports, always in the same order; it no longer drops pages when the selected provider lacks them. A page the selected provider lacks opens with the account last used for that page, or the first account that has it. The picker still scopes each page's content to the selected provider. Choosing a Lemida course in the picker narrows the Assignments or Materials page in place, in sync with its course chips, instead of switching the bar to course sections; OpenU courses keep their course sections. Lemida activity details open as their own page (bar hidden, Motion page transition and predictive back), like Documents' drill-down pages. Hide Studies from navigation while retaining assignment study handoff. Assignments has no redundant title bar; retain its course picker and refresh/sign-in controls.

On 19 November 2026 the user asked for Webtop sign-in to stay inside Scholix, never in an outside browser. Sign in on Webtop opens Webtop's own page in Scholix, hosted the way Webtop's Android app hosts it, and saves the resulting session into the account (docs/webtop-sign-in.md). Webtop's servers block requests without a browser User-Agent, so every Webtop request must keep one.

When a page can't sign in to a provider, show the provider's or Ministry sign-in's own reason rather than a generic "Please re-login", and offer Sign in again, which opens that provider's account sheet over the page and returns to it when closed.

Materials is currently available only for Lemida and OpenU. Settings is always the last visible navigation item, including when another page comes from overflow; Settings itself has a Back button. Attendance portions settings belong to a provider account and subject, and open from that subject's attendance card rather than general app settings.

The assignment action is named Open in Documents. Its Motion device picker opens the target's study/note choice. Assignment study handoff transfers real fstudy questions and sources. Documents offers a folder choice on creation and can convert an existing note into the linked study, preserving its writing, name and folder while adding the assignment content. Documents owns the study's stable ID, name, location, answers and progress. Reopening an assignment must retain that ID after renaming or moving the study, refresh Scholix's displayed reference, and never overwrite existing work.

Locker is the single top-level locker page. Keep Contents and the Lockerim integration inside it. Saved numeric and dial combinations are device-local, encrypted, and excluded from backup; preserve leading zeros and each dial step's direction and turn count.

Use an emulator for Android UX previews. Do not remotely access the user's physical Pixel 10 Pro unless the user explicitly requests it again.

On 30 December 2026 the user asked for Webtop updates to appear as Feldman Launcher cards: when the Webtop app notifies, Scholix finds what changed and publishes a grade, schedule or attendance card, never a notification of its own (docs/launcher-cards.md). Later that day they asked Scholix to take over Webtop's messages too: Scholix listens to the Webtop app's notifications, shows new messages as cards, and clears a notification only once its card is up.
