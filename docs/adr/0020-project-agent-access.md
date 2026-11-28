# ADR 0020: Agent access kept per project

Status: accepted and implemented. Date: 2026-11-17, amended 2026-11-28 (where the configuration
is kept: decision 1 and 6). Amends [ADR 0004](0004-mcp-server.md) §4 for projects; a standalone
model is unchanged.

## Context

ADR 0004 keeps the desktop endpoint's clients and credential hashes in memory and binds any free
port. Both die with the endpoint, so every time a project is reopened the user enables access,
adds each client again and reconfigures every agent with a new URL and credential. Users want
to configure the agents of a project once and reuse them whenever the project is open, to switch
a client off for a while without losing it, and to remove one for good.

## Decision

1. **Each project has its own agent configuration, kept by the user.** It holds the port,
   whether access is on, and the clients: ID, name, mode, `active`, the SHA-256 hash of the
   credential, and when it was added. It is kept in the user's settings folder, in
   `agents/<SHA-256 of the project folder's resolved path>.json`, together with that path and
   the project's ID; it applies to a project only in that folder and with that ID. It is per
   user and machine: teammates do not inherit clients whose secrets they never had, and ports do
   not collide between machines. One file per project keeps windows on different projects from
   writing the same file. Writes are atomic (fresh temporary file, then move).

   *Amended 2026-11-28.* The configuration was first kept in the project's
   `.architect-local/agents.json`. Git ignores that folder, but it is not a boundary: a zip, a
   shared folder or a repository that force-adds the file carries it, and opening such a
   project started its endpoint with clients the recipient never approved. The project's ID
   alone cannot identify the configuration either: every copy and clone carries it.
2. **Only hashes are stored.** The credential is still random, 256 bits and shown once; the
   agent keeps it in its own configuration. The hash cannot be turned back into a credential,
   so reading the file grants no access. Model files and logs never hold either, and the
   credential itself is stored nowhere.
3. **The port is fixed once chosen.** The first time access is enabled for a project the user
   chooses a loopback port (1024–65535, a free one is suggested). It never changes by itself:
   if it is taken, enabling fails and says so, rather than moving agents to another port. The
   user can change it explicitly while access is off, after confirming that configured agents
   need the new URL.
4. **On and off are remembered.** Access the user leaves on starts again when the project is
   opened, on its port, with its clients restored from their hashes. Turning access off is
   remembered; closing the project or the window is not turning it off.
5. **Deactivate and remove are different.** Deactivating keeps the client and its credential
   but refuses every request (HTTP 403, `ACCESS_DENIED` for calls already past the filter and
   for edits queued behind the session lock) and ends its sessions; activating restores it.
   Removing revokes the credential and deletes the client from the configuration; it never
   works again. Both, and mode changes, can be made while access is off.
6. **Unconfirmed settings are offered, never applied.** Settings that may be meant for the open
   project but that the user has not confirmed for it are shown in the Agents view, with their
   port and clients, to be used, discarded or left for later: a legacy `agents.json` in the
   project folder (deleted there once imported or discarded), the user's settings for the
   folder made for another project ID, and the user's settings for the project's ID in a folder
   that no longer holds it (a move; a folder that still holds it is a clone or worktree, which
   starts with none). Using them is possible only while access is off.

## Consequences

- An agent configured once reconnects whenever the project is open with access on.
- A stolen `.mcp.json` remains a credential until its client is removed, now across sessions:
  the Agents view lists every client with its state, and removal is immediate.
- A malformed settings file is reported in the Agents view and treated as empty; the next change
  rewrites it.
- A project's agents depend on its folder: moving or renaming the folder turns access off until
  the user moves the settings in the Agents view. Settings of deleted projects stay in the
  settings folder; they are small and never apply elsewhere.
- Two windows on the same project compete for the port: the second reports it in use.
- Standalone models keep ADR 0004's behaviour: any free port and in-memory clients.
