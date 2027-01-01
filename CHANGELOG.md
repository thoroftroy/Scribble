# Scribble changelog

## v0.15.0

- **Long notes and big text files are fast.** Typing in a long file used to lay out the whole file again at every letter. Now only the paragraph you type in is, so a file of 400,000 characters types like an empty note. Undo, formatting, lists and links work as before
- **A handle at the side to get around**, like in Google Docs: drag it to fly through a note, with its headings beside it. Tap a heading to go there
- **You stay where you were.** Going to another app or another tab and back no longer scrolls the note to the cursor or the end
- The line with words and characters stays on one line, and the ruled lines below the text keep the distance of the text with large system fonts
- **Every question and name box follows your look.** Many of them had stock purple buttons, and stayed light in the dark looks

## v0.14.1

- **Cards no longer lie over each other** (reported 25 December). The animation that moved cards to a new place is gone from this view: it could leave cards drawn where they used to be. Sketches keep the same height while their picture loads, so the cards under them stay put
- **More room for your notes**: once you scroll down, the panels about folders slide away. They return at the top
- Back closes an open menu again. On Android 13 and later it did nothing

## v0.14.0

- **Folder panel**: the tree slides in from the left over a note or the list, with search. Hold a folder or note for more
- **Tabs**: notes you open stay in a row at the top, also after a restart. There is a switch for them in Settings
- **Files on a computer can't lose edits.** What you type is kept on the phone until it has arrived, a failed save is tried again and says so, and when both sides changed the same lines both versions are kept
- **You always see where a file is and whether it is saved**, in a line at the top that stays put while you scroll. It also shows for text files opened out of a synced folder. The bar at the bottom says Saving or Saved
- Changes made on the computer show up in the open file
- **The page follows the cursor while you type**, also with the keyboard open and in notes with tables
- Notes open where you left them, and the list keeps its place
- Cards or list is remembered; opening a folder from the computer no longer changes it

## v0.13.4

- **A file from your computer opens where it is.** Opening a text file from Ripple or Wayfinder used to save a new copy on the phone every time, leaving copies of different versions on both devices. Now Scribble edits the file on the computer itself, saves straight back to it (merging with changes made there meanwhile) and opening it again opens the same note. Opening from Ripple's Files screen needs the matching Ripple update
- **Sorting a table column handles real-world numbers.** 9 comes before 10 also for 1,000, $5, 12%, "9 kg" and "item 10"; empty cells go last

## v0.13.3

- **Swiping a row works every time.** A second swipe on the same row could repeat the first action instead of the one shown, and a row brought back after swiping it away could stay hidden. A shorter swipe is enough now, and a quick swipe is no longer taken for a tap

## v0.13.2

- **A note shared with your computer says how it is doing.** Offline, or with the computer out of reach, the label turns amber and explains that the note is saved on this phone and will be sent. Once it has gone over it says it is saved on the computer too. Needs Ripple 0.10.2
- Such notes are sent after each pause in typing, and at once when the connection is back
- Fixed: changing the title of a file opened from outside Scribble and then typing on could bring back a second file under the old name. For a note shared through Ripple, the new title now reaches the computer as well

## v0.13.1

- Fixed: opening a file from your computer while Scribble was already running brought Scribble to the front and then nothing opened. The file was still being read when Scribble dropped the request
- The same fix applies to any file opened from another app that takes a moment to read

## v0.13.0

- **Open a folder from your computer.** Tap "Open a folder from your computer", find it (type part of its name, or browse), and open it. Every folder and file inside shows as a tree, like an Obsidian vault, and you edit the real files. What you write is on the computer a moment later, and what changes there shows here by itself, even in the note you have open. Needs Ripple 0.10.0 on this phone and Ripple 0.1.34 on the computer; if the computer's is older, Scribble offers to update it
- **Works away from the computer too.** The folder is kept on the phone, so you can read and write with no connection. It catches up when the computer is back. If the same file changed on both sides, the edits are put together, and if they touch the same lines both versions are kept
- The tree shows every file, not only notes: code and other text files open in the editor, pictures and PDFs open in their app
- The bar at the top says which folder is open and whether it is in sync. Tap it to switch
- The last words typed are saved at once when you leave a note, instead of being lost if you were very quick
- A file keeps its exact name when you only edit its text
- Switching folders no longer keeps the old folder's open and closed state

## v0.12.3

- Double-tap a word in any text box to select it, like everywhere else on the phone. Before, a double tap only moved the cursor

## v0.12.2

- **Spaces work in tables.** Typing a space in a table cell did nothing: the cell was saved and tidied after every key, which removed the space before the next word arrived. Cells now keep exactly what you type
- **Table cells wrap.** Long text in a cell now wraps onto more lines and the row grows to fit, instead of scrolling out of sight in one line. Each column is as wide as its text needs, up to a limit, so short columns stay narrow

## v0.12.1

- **Says what is on your computer.** A Ripple notepad (a note Ripple keeps in step with a computer) shows a bright "Shared with your computer through Ripple" tag above its title, the same tag Memories and Wayfinder use. Opening a text file from a computer says plainly that Scribble saved a copy on this phone and the computer's file stays as it was

## v0.12.0

- **Print or save as PDF.** A note's menu now has Print or save as PDF: headings, bold and italic, lists, ticked and unticked tasks, tables, quotes and code come out as a clean page, and Android's print screen offers Save as PDF as well as your printers

## v0.11.1

- **No more freeze while editing in a big vault.** Finding the notes that link to the one you open read every note in the vault on the screen's own thread, each time a note opened or its title changed, so a big vault could stall the editor and Android reported Scribble as not responding. Each note's links are now remembered and the search runs in the background

## v0.11.0

- **Long notes no longer freeze while you type.** Formatting a note used to rebuild its patterns for every line on every key press; on a long note with tables that took most of each frame. Typing is now much smoother
- **Select across tables.** When a selection reaches a table, tap Extend the selection across the table to carry on through it. The note then shows its tables as text so one selection can cover text, tables and text, and Copy and Cut take all of it. Show tables puts the grids back
- Opening a text file from Ripple, Wayfinder or another app now always opens that file (it could open Scribble without it), and a file that takes a moment to arrive shows that it is on its way

## v0.10.2

- Fixed the thin bright horizontal lines across the moving background: the strips of light were drawn overlapping by a pixel, so every strip edge showed. They now meet exactly and fade smoothly

## v0.10.1

- Rows that scroll sideways (chips, filters, tabs) now fade at the edge where there is more, show a small arrow you can tap, and nudge once when first shown, so it is clear there is more to scroll to

## v0.10.0

- Live formatting while you write, like Obsidian: headings are big and bold, **bold**, *italic*, ==highlight==, `code`, ~~struck~~ text, [[links]], #tags, quotes and ticked tasks all look the way they will read. The Markdown marks stay in the text, just faint, so your files open the same in Obsidian. Turn it off in Settings › Editor
- A formatting bar above the keyboard: link, heading (tap again for smaller, then off), bold, italic, task, bullet and numbered lists, tag, quote, strikethrough, highlight and code. "Cursor ▸" switches to the old cursor and selection keys
- Type [[ and Scribble suggests your notes as you go; tap one to finish the link, or "+ New note" for a note that doesn't exist yet. With the cursor on a link, an "Open" button takes you to that note
- Following a link remembers where you were: Back returns to the note you came from instead of the list
- Backlinks ("Linked from") now show at the bottom of a note while you edit it, not only in preview
- If you are still using Scribble's private folder and you have an Obsidian vault on the phone, the home screen offers it by name: one tap opens it, with its folders as a tree
- The ruled lines sit under each line of text again, even with headings
- A folder with one note says "1 note", not "1 notes"

## v0.9.2

- The moving background holds still while Battery Saver is on, so it uses next to no power then. It still changes with what the app is doing

## v0.9.1

- While you write, the note's paper is a little see-through, so the background shows faintly and the letters you type float up where you can see them (they used to start behind the keyboard)

## v0.9.0

- The letters you type float up through the background and fade, and the pages drift faster while you write
- The background answers your finger: a tap sends rings out and pops what it lands on, and dragging or scrolling leaves a wake and stirs the scene. Saving, adding, deleting and finishing things send a wave of colour through it, and an error gives a red shudder
- The animated background now has a picture of its own behind everything: pages drifting down. It is faint, so text stays easy to read
- Aqua changes far more through the day: a rose dawn, gold sunrise, turquoise morning, deep azure noon, warm afternoon, orange sunset, violet dusk and a real dark night with the moon shimmering through the water and glowing plankton. Now and then a cloud passes over and the light dims
- Super's space changes with the time of day too: a dark night with brighter stars, a rose dawn, teal morning, cobalt noon and a red and amber sunset
- Opening the app no longer sprays a burst of fast symbols across the background; celebrations are a gentle lift of a few symbols, and only for something you just did

## v0.8.0

- While you write, the background slows right down so it never pulls at your eye, and every hundred words you add gets a small burst. Sketching has its own pencil symbols

## v0.7.4

- The symbols drifting in the background are smaller and fainter so they no longer crowd text; selected segments and chips are readable in every look (including Super); the warning banner at the top has a solid backing so its text is easy to read

## v0.7.3

- The animated background is now drawn directly on the screen at full sharpness instead of a small picture stretched up, so it is smooth and no longer looks pixelated; the grain over it is much subtler, and long tab names (like Feedback) shrink to fit instead of being cut off
- Looking for Obsidian vaults and for documents on the phone now shows live progress: folders checked, what it has found so far and which folder it is in

## v0.7.2

- At night the animated background gets a stronger wash, so text stays easy to read on dark scenes

## v0.7.1

- Each app's animated scene now has its own drifting symbols (maths signs in Abacus, notes in Echo, arrows in Wayfinder and so on), and the scene is a little clearer while text stays easy to read
- Animated backgrounds reworked after your report: they are drawn at a higher resolution and smoothly at 24 frames a second without slowing the app down, and no longer show horizontal lines

## v0.7.0

- Open an Obsidian vault in one tap: Scribble finds the folders on your phone that contain a vault and lists them
- Every app window now has the animated scene behind it, in the app's own colour (for example orange water in Abacus, green in Pulse, purple in Scribble), following your Aqua, Bliss or Super look and the real sunrise and sunset. Motion Reduced shows a still picture and Off turns it off
- Help buttons (?) explain the more confusing settings

## v0.6.2

- Fixed a gap above the keyboard in screens with a bottom tab bar: the tab bar now steps aside while you type, so you can see what you are writing

## v0.6.1

- Can open a file by path when another Wonderdesk app asks, so Ripple notepads edit straight in Scribble

## v0.6.0

- Open any folder as a vault from the top of the main screen: pick a folder, switch between recent ones, or open the whole phone as one tree. Sub-folders show as a tree like Obsidian
- The folder choice is no longer buried in Settings

## v0.5.21

- Tables now show as real tables while you edit, not just in preview. Tap a cell to type, tap the arrow on a heading to sort, align, add, move or delete columns, use the handle on a row to add, duplicate or delete it, and drag the handle to move the row. + Row and + Column are under the table
- The folder tree is now the main view: a clear Folders, Cards, List switch under the filters, every folder open at first, a button on each folder to add a note or a folder inside it

## v0.5.20

- New Insert menu in the editor: a table (you choose the rows and columns), a picture from your gallery (kept with the note and shown in preview), checklist item, heading, bulleted or numbered list, quote, code block, divider, note link, web link and the date and time

## v0.5.19

- A row of cursor and selection buttons sits above the keyboard: move by letter, word or line, a Select switch that turns every move into extending a selection, select word, line or everything, and cut, copy and paste. Turn it off in Settings
- The cursor now stays on screen as you move it or type at the bottom of a long note
- Tables copied from Obsidian, web pages and spreadsheets paste as real Markdown tables, including rendered tables (tab separated or HTML) and tables written without the outer pipes
- Tables in preview cope with escaped pipes, line breaks inside cells and rows without the outer pipes

## v0.5.18

- Settings are grouped under clear headings: text, typing and notes

## v0.5.17

- New settings: title new notes with today's date, and text new notes start with, such as a checklist

## v0.5.16

- New setting: how many lines of each note show on its card

## v0.5.15

- Text size and accent colour chosen in Control Room now apply here
- New Rotate with the phone switch in Settings

## v0.5.14

- New editor settings: text size, line spacing, ruled lines, typewriter font, autocorrect, capitalisation, word count bar and save delay

## v0.5.13

- Loading screens now say what they are doing instead of showing a bare spinner
- Wording tidied so no sentence needs a dash

## v0.5.12

- Long-press a note for Delete (it goes to the Trash, like swiping), next to Pin and Open
- Titles shrink to fit instead of being cut off
- Fixed a rare crash from Android's scrolling-screenshot feature

## v0.5.11

- Fixed: after switching to the tree or list view, Scribble could crash every time it opened. It now opens normally again on its own
- Notepad widget: checklist lines tick straight from the home screen (Android 12 and newer), headings stand out, and each widget can show the note you pick or your pinned/latest note

## v0.5.10

- Today's note (⋮ menu): one note per day, like Obsidian's daily notes. Opens today's or starts it with a plans checklist
- New from a template: Journal, Meeting, Checklist, Recipe, Project (with a task table) and Reading notes
- Fixed a crash when moving around with arrow keys or Tab while a screen was closing

## v0.5.9

- Lighter on the battery: in the Super look the drifting sparkles settle after a few seconds without a touch (the next tap wakes them), so a screen you're reading no longer redraws 25 times a second

## v0.5.8

- Changing the look in Control Room now restyles this app's widgets straight away, with no refresh or restart

## v0.5.7

- Widgets: choose the title colour in each widget's settings (automatic, white, dark, Aqua blue, Super pink or gold), on top of the background looks

## v0.5.6

- Markdown tables: written as | Column | Column |, they show as a real table in Preview. Tap a column heading to sort by it (numbers sort as numbers); tap again to reverse. The note is sorted too
- Insert table button in the editor toolbar starts a ready-made table
- Folder tree like Obsidian: the view button now cycles cards, list and tree. Folders named like “Work/Projects” nest inside each other and open with a tap
- Preview shows smaller headings and indented bullet lists

## v0.5.5

- List view: switch between cards and a list from the toolbar; in the list, swipe a note right to pin it or left to move it to the Trash
- Widgets can now match your look: new Bliss blue and Super neon backgrounds, and “Match my Wonderdesk look” follows whatever Control Room is set to

## v0.5.4

- Fixes from a full round of stress testing on every screen

## v0.5.3

- Remind me: set a reminder on any note (in an hour, this evening, tomorrow morning or any date and time); the notification opens the note
- Tap the tab you're already on to glide back to the top of its list
- Switches Android greys out as a “Restricted setting” are now explained: the guide walks you through unlocking them in three clear steps, and keeps showing them until the switch is really on (before, on Android 15 and newer it could hide the only hint)
- Nothing required stays hidden: if Android is blocking something the app needs, a slim banner says what and takes you straight to the switch, and Settings › Permissions and access lists everything with its state

## v0.5.2

- Notes glide into place when you add, pin or delete them
- Smoother everywhere: new screens, tabs and Settings ease in instead of snapping, and buttons, tabs, chips and switches give a light tap you can feel (following your phone's touch-feedback setting)
- Android's predictive back: the back gesture shows a live preview of where you're going
- Super look: tap sparkles now match Bliss Player: soft glowing sparks with trails, drifting rainbow colours and a faint aurora, instead of big solid circles

## v0.5.1

- Much faster and smoother: the app is now built optimised (the way Play Store apps are), so screens open quicker, scrolling is fluid and the APK is about a quarter of the size
- Screens and lists no longer decode pictures on the main thread, and skip redrawing parts that didn't change

## v0.5.0

- Polish and stability fixes from the suite-wide test pass
- Works properly in landscape: tabs move to a rail at the side so the content keeps its height, and screens that ran out of room now scroll
- If the app ever crashes it says so next time it opens and offers to send a report (only the error, app version and phone model, with file names and links removed). Turn on automatic sending in Control Room › Wonderdesk
- Lists can no longer crash when two items share a name

## v0.4.0

- Polish and stability fixes from the suite-wide test pass
- If the app ever crashes or freezes, a report goes to Control Room so it can be shared and fixed
- App icon art is larger and fills its tile without being cut off

## v0.3.1

- Edit documents anywhere on your phone: with all files access, the new “On this phone” view lists every text and Markdown file, and edits save straight into the original
- Opening a .txt or .md file from Wayfinder or another app edits that file in place instead of making a copy
- Notes folders on the phone are read directly instead of through Android's picker, which is much faster for big vaults
- App icon redrawn so nothing is cut off: round icons fill the space, the rest sit on an Aqua tile
- Smoother and lighter on the battery: the window background no longer animates, tap effects sleep until you tap, and nothing ticks while the app is in the background
- Opening the app no longer waits on Control Room to read the suite look

## v0.3.0

- Notes are real Markdown and text files in folders, usable as an Obsidian vault
- Markdown preview, [[links]] with backlinks, checklists
- Paint-style sketches and a notepad widget
