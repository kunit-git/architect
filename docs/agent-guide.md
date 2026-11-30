# Agent setup guide

Architect lets an AI agent analyze or edit a model through the Model Context Protocol (MCP). The
server is part of `architect.jar`; it needs no AI provider, API key or network access. This page
is the quick start; the full tool contract, error codes and rules are in [mcp.md](mcp.md).

## Choose a connection

| You want | Use |
| --- | --- |
| An agent that only reads a model on disk (review, questions, documentation) | stdio, read-only |
| An agent that edits a model nobody has open | stdio, read-write |
| An agent working alongside you in the desktop editor, seeing your unsaved edits | Desktop HTTP endpoint |

Read-only is the default everywhere. An agent can never raise its own access, run commands,
access other paths or create Git commits.

## Stdio (the agent starts Architect)

Generic client configuration:

```json
{
  "mcpServers": {
    "architect": {
      "command": "java",
      "args": ["-jar", "/absolute/path/architect.jar", "mcp",
               "--model", "/absolute/path/my-model", "--mode", "read-only"]
    }
  }
}
```

Claude Code:

```sh
claude mcp add architect -- java -jar /absolute/path/architect.jar mcp --model /absolute/path/my-model
```

Codex:

```sh
codex mcp add architect -- java -jar /absolute/path/architect.jar mcp --model /absolute/path/my-model
```

Use `--mode read-write` to allow edits. A read-write server takes the model's lock, so close the
model in the desktop first (or use the desktop endpoint below). Edits stay in memory until the
agent calls `save_model`; unsaved edits are discarded when the server stops.

For a [project](projects.md), pass `--project /absolute/path/project` instead (optionally with
`--model <name>` to open one at startup). `--model` alone does not limit the agent to one model:
when the folder is a model inside a project, the server serves the whole project with that model
open, so the agent can list and open the project's other models. The agent calls `list_models`, `open_model` and
`create_model`, names the model with `model` in other tools while several are open, saves with
`save_model` (so the other models see its new elements), and `close_model` when done. To extend a
modeling language, the agent reads the profiles with `list_profiles` and `get_profile`, starts an
extension of a bundled one (for example UML) with `create_profile`, evolves it with `edit_profile`,
and moves models to it with `plan_profile_upgrade` / `apply_profile_upgrade`.

## Desktop (attach to the open model or project)

1. Open the model, or the project, in Architect. Inside a project, agents can open, create and
   close the project's models; they appear in your tree, and your active model stays active.
2. **Model › Agent access…** enables the local endpoint (127.0.0.1 only).
3. **Add client…**: give a name and choose *Read-only* or *Read/write*. The dialog shows the URL,
   a one-time credential and ready-made configuration, for example:

   ```sh
   claude mcp add --transport http architect http://127.0.0.1:<port>/mcp \
     --header "Authorization: Bearer arch_…"
   ```

   Codex (`~/.codex/config.toml`):

   ```toml
   [mcp_servers.architect]
   url = "http://127.0.0.1:<port>/mcp"
   http_headers = { Authorization = "Bearer arch_…" }
   ```

4. The **Agents** view (Alt+5) lists clients and every tool call. Change a client's mode,
   **Deactivate** it or **Remove** it at any time; it takes effect on the next request. **Undo agent change** reverts
   one agent change set when nothing later touched the same records; agent edits also appear in
   Edit › Undo as "Agent ‹name›: …".

Agent edits appear immediately in the tree, diagrams and form. Saving (by you, or by the agent
with `save_model`) writes your edits and the agent's together; nothing is committed to Git.

## Suggested prompts and workflows

**Review a model (read-only)**: "Summarize the components in this model, which interfaces each
provides and requires, and list validation problems." The agent reads the catalog summary in
`get_model_info` and the entries it needs with `get_catalog`, then uses `search_items` (optionally limited to `stereotypes` such as
`org.architect.uml:Component`), `get_items`, `get_relationships` (interface realizations and
usages show what a component provides and requires), `find_usages`, `get_diagram` and
`validate_model`. Nothing changes.

**Check an XMI file (read-only)**: "What would importing `library.xmi` into the Imports package
change, and what would be lost?" The agent passes the file's text to `preview_import` (format
`uml-xmi`) and reads the counts, the planned creations and updates and the report;
`export_model` returns the model as XMI. Nothing changes; the import itself is done in the
desktop or with `architect import-xmi`. SysML v2 and KerML models take `sysml-text`,
`kerml-text`, `sysml-xmi`/`kerml-xmi` and `kpar`; a `.kpar` archive is binary, so
`export_model` returns it base64-encoded (`encoding: "base64"`) and `preview_import` takes it
the same way.

**Edit (read/write)**: "Add a Notifications component under Components that requires
IOrders, add it to the 'Shop components' diagram and save." The agent previews a change set
(`preview_change_set`), applies it with the current `expectedSessionId` and `expectedRevision`
and an idempotency key
(`apply_change_set`), checks `newFindings`, and saves (`save_model`, with `dryRun` first in a
shared desktop session). Deletions always need a preview token, so the deleted scope is reviewed
first.

## Troubleshooting

| Symptom | Cause and fix |
| --- | --- |
| Read-write stdio server exits with "locked" | The desktop or another server has the model open: attach through the desktop endpoint instead |
| `STALE_REVISION` | Someone else edited meanwhile: the agent should re-read and rebuild its change set |
| `STALE_ENVIRONMENT` | The model's profile version changed: re-read `get_model_info` and rebuild |
| Server exits with `UNSUPPORTED_FORMAT_VERSION` | The model is in format 1, which Architect no longer opens |
| `ACCESS_DENIED` | The client is read-only (give it read-write access in the Agents view), deactivated (**Activate** it again in the Agents view) or removed (its credential never works again: add a new client and connect with the new credential); or the agent tried to undo another client's change set (agents can undo only their own, so changing access does not help) |
| `EXTERNAL_CHANGE` on save | Files changed on disk (for example `git pull`): reload in the desktop, then save |
| Unsaved agent edits lost | A stdio read-write server was stopped before `save_model` |
