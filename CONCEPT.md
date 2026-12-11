# Allowlist Browser: the concept

This file describes what the Allowlist Browser is for and what makes it what it is, so anyone,
or their AI, can build their own version with the same values. How this version does it is in
[IMPLEMENTATION.md](IMPLEMENTATION.md).

## The purpose

Built for Christians who want their habits online to reflect their love for Jesus and their neighbors.
People of any faith or none are welcome to use the same tools.
Choose the sites you need with someone who will pray with you when temptation is strong.
The Holy Spirit grows self-control as we walk with him. A boundary you agree on in daylight can
help you keep that commitment later (Galatians 5:16, 22–23).

In Allowlist only mode, the browser checks what opens against the agreed list. A single-browser
phone setup also requires Android controls and a review of the apps the person uses every day.

## Core values

1. **Only what's chosen opens.** The list is an allowlist: sites and single pages that are on
   it open, and nothing else does. Not a blocklist that tries to guess what's bad.
2. **Adding takes two people; removing takes one.** Adding to the list needs the PIN held by your
   trusted partner. Taking things off is always easy for the person using it, unless
   the trusted partner turns that off. They also approve requests for new sites.
3. **No quick way around it.** Reinstalling must not reset everything at once: after a fresh
   install there's a waiting period before the chosen list opens, measured in a way that changing
   the clock can't shorten. A choice made in a weak moment gets time to be reconsidered.
4. **Brought into the light.** At install, ask the person to tell their trusted partner and set up the phone together.
   When the chosen list opens, invite them to test it and arrange their next conversation.
5. **Honest about its limits.** It controls this browser only. It says plainly that it doesn't
   lock other apps or browsers, can't stop uninstalling, and that an approved site can still
   show something harmful.
6. **Private.** No accounts, no analytics, no advertising, no connections to the developer.
   The list, PIN and history stay on the phone.
7. **Encouragement, not shame.** Scripture on each new tab, and gentle, grace-filled wording.
   Slips meet more grace, not condemnation.
8. **Free and given away.** No payment, no promotion, and the idea is free to rebuild.

## Requirements

**The list**
- Whole sites, with or without their subdomains, and single pages (a page and the pages under
  it) without the rest of their site.
- Parts of pages (pictures, scripts, styles, audio) from other hosts are refused unless allowed,
  either for every page or only for the listed page that needs them.
- Every connection the browser makes is checked against the list, not only the address typed:
  links, redirects, frames and background requests too. When in doubt, refuse.
- "Blocked on this page" shows what a page tried to load and what each host is, so a missing
  part can be requested precisely.
- A built-in starting list (for example Bible sites) is all that opens during the first wait, so
  there's something good to read and listen to.

**The trusted partner and the person**
- The trusted partner's PIN protects every way of adding to the list or loosening it. Wrong guesses make
  the person wait longer and longer, measured so that changing the clock doesn't help.
- The person can ask for a site or a single page to be added, including straight from the "Not on
  the list" page, and can withdraw a request.
- The person can take sites off the list without the PIN, unless the trusted partner turns that off.
- The list can be saved to a file and loaded again (loading needs the PIN), so a forgotten PIN
  means reinstalling and waiting, not losing the list.

**Time groups and the block list**

These controls help adults decide in advance how their phone will serve them. Romans 12:1–2
shapes that purpose. The person chooses boundaries with a trusted partner and can tighten them
when they discover something they want to stay away from.

- With the PIN, create named groups such as Day, After school, or Weekday night. Add as many
  windows as needed, each with a start time, a stop time and one or more days of the week.
- The start minute is included and the stop minute ends access. A stop earlier than the start
  runs into the next day. Friday 10 p.m.–1 a.m. ends at 1 a.m. Saturday. Use different start
  and stop times. Any open window opens the group.
- Assign each site or single page to a group or leave it always available. All matching groups
  must be open. For example, a scheduled page stays restricted even under a site set to Always.
  Renaming a group keeps its assignments. Reassign its entries before deleting an in-use group.
- The trusted partner chooses the **browser mode** under Settings › Admin › Browser mode:
  **Allowlist only** (the default) or **Scheduled general access**, which ties general access to
  one weekly group. During its open windows, off-list pages can open. Active blocks and each
  entry’s own allowed hours take priority. Choosing or changing the schedule there ends any pause.
- General access is never set unknowingly. Before it is turned on (in Browser mode or by
  importing a list that has it), the trusted partner reads that most sites open during its
  hours (all of them if the Block list is empty) and ticks that they understand. When a list with
  general access opens after the first wait, a screen says the same and needs the same tick.
- When a General access group has been set, the browser menu lets the person switch to allowlist
  only, even before the window opens. The pause survives restarts and later windows. Resuming
  restores the trusted partner’s schedule. Pausing and resuming need no PIN because neither goes
  beyond what the trusted partner set; the same buttons appear in Browser mode.
- Move any listed site or page to the block list. You can also block a particular host or page
  within a broader rule. A block overrides every matching allowance, including rules for
  embedded content. A domain block matches the chosen host and includes subdomains only when
  selected. A page block includes pages under that path.
  The trusted partner can keep a block active at all times or assign it to a weekly group. Adding
  a block by address preserves any matching allow entry.
- The trusted partner can turn off blocking without the PIN, independently of removal without the PIN.
  Unblocking requires the PIN. Removing a block can expose a matching broader allow rule.
  A moved entry must be added again if you want to restore it.
- A timed site closes when its hours end, including tabs in the background. The app explains
  the restriction and leaves reopening to the person. The weekly schedule follows the phone’s
  local clock and time zone. Someone who can change them can change which windows are open.
- Older lists load in allowlist-only mode unless General access is explicitly configured.
  During the first wait, blocks can restrict the starter list. Scheduled allowances take
  effect with the saved list after the wait.
- Settings opens a dedicated screen for each list. Both include domains and single pages,
  mark single pages with `(pg)`, and provide Date added and A–Z sorting.

**Settings layout (0.9.2)**

Settings separates what the person uses every day from what only the trusted partner changes.

- Everyday sections, open to anyone: **Allowlist**, **Block list**, **Ask for a site**,
  **Browser** (theme, address bar, privacy, music, verses). Both lists link to **Backup** and can be
  read without the PIN. Editing them needs it, except removing or blocking when the trusted partner
  allows that. Ask for a site shows the person’s waiting requests and lets them withdraw one.
- **Admin**, behind the PIN, holds the sections that change what can open:
  - **Browser mode**: Allowlist only or Scheduled general access, its time group, and pause/resume.
    Anyone can pause general access; resuming it needs the PIN unless the trusted partner allows otherwise.
  - **Requests**: approve or decline what the person asked for.
  - **Time groups**: the weekly windows used by browser mode, entry hours and timed blocks.
  - **Site rules**: helper hosts for pictures, scripts and styles, the permission switches, and
    CAPTCHA checks.
  - **PIN**: change it. A Lock button locks Admin again without leaving Settings.
- An “Unlock to edit” button on another section asks for the PIN and returns to that section.

**A real browser**
- Its own engine, so it doesn't depend on any other browser on the phone.
- Tabs, bookmarks, back and forward, an address bar the person can read and copy, music that keeps
  playing with the screen locked, light and dark themes.
- Privacy defaults: no telemetry calls to big companies, Google Safe Browsing on by default only
  while general access is set, off with Allowlist only (it can only stop a page, never open one), trackers blocked, no
  location, camera, microphone or notifications for sites. Downloads only from sites and pages on
  the list (never from sites open only through general access), each confirmed and kept inside the
  browser until saved out. Anyone can turn downloads off; only the PIN turns them back on.

**Scripture**
- A verse on each new tab and in the reminders, with its translation code and access to its
  publisher’s notice. The repeated CSB credit starts collapsed. The complete credit is directly
  readable in About and licences.
- The verses can be replaced with the person's own, in any translation.
