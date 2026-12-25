# The Raika agent

Raika is the default persona. It is an agent: it can use tools, remember things about you,
and follow your standing instructions. Character personas replace Raika's personality but
keep the same app.

## Config files

Raika is configured with three Markdown files, edited in **Agent → Memory** or from the
terminal at `/root/.raika/`.

| File | Purpose | Sent to the model |
|---|---|---|
| `SOUL.md` | Who Raika is: tone, values, habits. | When the Raika AI persona is active. |
| `AGENTS.md` | Your standing instructions ("answer in Indonesian", "prefer TypeScript"). | Every chat. |
| `MEMORY.md` | Facts about you. Raika adds lines with the `remember` tool; you can edit or clear it. | Every chat; roleplay gets a short version. |

`/workspace/AGENTS.md`, if present, is added as project instructions when Raika works in
the Linux environment.

### Context budget

On-device (LiteRT) models have small context windows, so they get a compact version: each
file is capped (a few hundred characters), the tool list is one line, at most 6 MCP tools
are listed, and tool output is cut to 1500 characters. Remote models get the full files.

Tap the context meter above the composer to see the breakdown: messages, summary, system
prompt, memory files, skills, MCP and Linux tool catalogs, retrieved knowledge, and free space.
**Models → Remote** shows token usage per model and a cost estimate (from the provider's
prices or a price you enter).

## Tools

| Tool | What it does |
|---|---|
| `execute_in_container` | Run a shell command in Alpine (cwd `/workspace`). Servers are detached automatically. |
| `read_file`, `write_file`, `edit_file` | Read with line numbers, write whole files, exact replacements. |
| `ensure_package` | Install packages with `apk`. |
| `list_daemons`, `stop_daemon` | Manage background servers. |
| `remember` | Append a fact to `MEMORY.md`. |
| `add_mcp_server` | Connect an MCP server (after your approval). |
| `web_search`, `generate_image` | When enabled in Agent → Plugins. |
| MCP tools | Any tool from a connected MCP server. |

`generate_image` takes `prompt` (or `prompts` for different scenes), `count` (1–4, drawn in
parallel), `caption` (shown with the pictures) and, for characters, `self` (default true in a
character chat). The character's avatar and the newest picture the user sent are passed as
references, tried in order: `images/generations` with `image` / `images` data URLs (9router),
`images/edits`, `chat/completions` with image output, then a text-only request. The prompt is kept out of the chat but sent back to the model in
history. Sending pictures is the one tool that also works in Roleplay mode.

Models that write tool calls in their own native format (DeepSeek, Qwen, Llama, Mistral, GLM, Kimi,
gpt-oss, Claude-style) are translated to the app's `<tool_call>` form as the reply arrives
(`core/remote/NativeToolCalls.kt`), so open-weight models work too.

The agent loop runs tool after tool until the task is done. With a remote model
(`ui/chat/AgentTurn.kt`) it keeps going when a reply goes wrong:

- A reply cut by the token limit, or by a dropped connection inside a tool call, is resumed. A
  half-written call never runs.
- Network errors and rate limits are retried after 3, 10 and 30 seconds.
- A tool call that can't be read, an unknown tool name, an empty reply, or "now I'll fix it"
  without a call is reported back to the model, up to three times in a row.
- The same command may run again after something changed (test, fix, test). Without a change it
  runs twice, a file read once.
- One turn makes at most 60 tool calls (8 rounds on-device).

If it has to stop early, the reply ends with the reason. Agent replies may use up to 4096 tokens
(a quarter of the context window on small models), even when the general reply limit is lower.

Tool calls are only read from what the model itself wrote. Text in a file, command output or web
page is never run as a call. Built-in tools keep their names: when an MCP server has a tool with
the same name, call it as `Server/tool`.

Tool calls show up as cards in
the chat; **Settings → Terminal → Tool details** sets how much they show (Quiet, Normal,
Full).

## MCP

MCP servers come in two kinds:

- **Linux command** (stdio): runs inside Alpine, for example `npx -y @upstash/context7-mcp`.
  Install the runtime first if needed (`apk add nodejs npm`). The first start can take a
  minute while `npx` downloads the package.
- **URL** (Streamable HTTP): a remote endpoint, with an optional bearer token stored encrypted.

Add them in **Agent → MCP** with **+**, or ask Raika ("install the context7 MCP"). Enabled
servers connect when the app starts. MCP tool calls ask for approval (Allow, Always for that
tool, or Deny) unless the permission level is Full access. "Always" belongs to that server at its
current address. When a server is replaced by one at another address, its saved token is removed.

## Permissions

Set in **Settings → Terminal → Permission** or with `/permission`.

| Level | Behaviour |
|---|---|
| **Ask** | Raika asks before everything that changes something, including file edits (with a preview), saving to memory and stopping a server, and before reading phone storage or saved chats. |
| **Auto** | Commands run without asking. Commands that can delete or send out personal files still ask; wiping the system, `/workspace` or `/sdcard` is blocked. |
| **Full access** | Commands and MCP tools run without asking. Commands that can delete or send out personal files, or wipe a system folder, still ask each time. |

`/permission allow <command>` always allows one specific command. Approval prompts only close
through their buttons; tapping outside or pressing back does not deny them. When two chats need
approval at once, the second waits for the first.

These checks read the command text. A script that Raika writes and then runs counts as one
ordinary command, so in Auto it can do whatever the Linux environment can reach. Keep phone
storage off unless a task needs it.

## Slash commands

| Command | Use |
|---|---|
| `/new` | Start a fresh chat |
| `/btw <question>` | Side question, answered above the composer and not saved to the chat |
| `/retry` | Regenerate the last reply |
| `/compact [focus]` | Summarize earlier turns to free context |
| `/model` | Switch the model |
| `/remember <fact>` | Save a fact to memory |
| `/search <query>`, `/image <prompt>`, `/remind in <n> minutes to <note>` (or `at 15:30` / `at 3pm`), `/remind tomorrow at 9am to <note>` | Tools |
| `/run <command>`, `/serve [port]`, `/stop-serve` (stops the preview server only; background servers keep running), `/env install \| wipe` | Linux |
| `/permission ask \| auto \| full` | Permission level |
| `/continue`, `/ooc <note>`, `/scene <direction>` | Roleplay only |
| `/help` | List commands |

Picking a command from the menu only fills the composer; you send it.

## Roleplay

In roleplay the character card leads the prompt. Raika's tool catalog and Linux tools are
left out, and only a short memory about you is added, so the scene stays in character.
