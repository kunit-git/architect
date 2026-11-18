# ADR 0020: Agent access kept per project

Status: accepted and implemented. Date: 2026-11-17. Amends [ADR 0004](0004-mcp-server.md) §4
for projects; a standalone model is unchanged.

## Context

ADR 0004 keeps the desktop endpoint's clients and credential hashes in memory and binds any free
port. Both die with the endpoint, so every time a project is reopened the user enables access,
adds each client again and reconfigures every agent with a new URL and credential. Users want
to configure the agents of a project once and reuse them whenever the project is open, to switch
a client off for a while without losing it, and to remove one for good.

## Decision

1. **A project keeps its agent configuration, locally.** `.architect-local/agents.json` in the
   project folder (the folder that ignores itself in Git, beside the project lock) holds the
   port, whether access is on, and the clients: ID, name, mode, `active`, the SHA-256 hash of
   the credential, and when it was added. It is per machine: teammates do not inherit clients
   whose secrets they never had, and ports do not collide between machines. Writes are atomic
   (temporary file, then move).
2. **Only hashes are stored.** The credential is still random, 256 bits and shown once; the
   agent keeps it in its own configuration. The hash cannot be turned back into a credential,
   so reading the file grants no access. Model files, user settings and logs never hold either.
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

## Consequences

- An agent configured once reconnects whenever the project is open with access on.
- A stolen `.mcp.json` remains a credential until its client is removed, now across sessions:
  the Agents view lists every client with its state, and removal is immediate.
- A malformed `agents.json` is reported in the Agents view and treated as empty; the next change
  rewrites it.
- Two windows on the same project compete for the port: the second reports it in use.
- Standalone models keep ADR 0004's behaviour: any free port and in-memory clients.
