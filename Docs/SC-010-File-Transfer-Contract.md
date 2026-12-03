# SC-010 File Transfer Contract (Pending Review)

**Status:** Proposed implementation detail; requires Team Lead approval before
integration or release.

This feature-specific contract uses the existing TCP connection, protocol
version, message codes, frame layout, and frame size limit. It does not use
`FILE_CHUNK` and does not change `MessageType`.

## Transfer sequence

```text
FILE_BEGIN JSON frame
exactly fileSizeBytes raw bytes
FILE_END JSON frame
RESULT JSON frame (Client → Server)
```

The raw body is not a protocol frame. `FILE_BEGIN` and `FILE_END` are the
framing boundaries for the body: the receiver consumes exactly the declared
number of bytes before reading the next protocol frame. The sender and receiver
use a bounded buffer and stream bytes directly; they do not split the file into
application-level messages or retain the entire file in memory.

## Proposed payloads

- `FILE_BEGIN`: `transferId` (string UUID), `fileName` (string basename),
  `fileSizeBytes` (non-negative integer).
- File body: exactly `fileSizeBytes` bytes from the selected source file.
- `FILE_END`: `transferId` (string UUID), `sha256` (lowercase hexadecimal
  SHA-256 of the bytes sent in the body).
- `RESULT`: `transferId` (string UUID), `success` (boolean), `message` (string
  or null). The Client reports success only after verifying the byte count and
  digest and moving the temporary file to the final destination.

Each TCP connection has one reader. Writes for `FILE_BEGIN`, the raw body, and
`FILE_END` are serialized as one transfer so that other frames cannot be
interleaved into the body. `RESULT` is correlated by `transferId`.

After sending `FILE_END`, the Server waits up to two minutes for `RESULT`.
This is a transfer-level wait only; it does not change the socket read timeout.
On timeout, the pending transfer is cleared and any late or unmatched result is
ignored. A result is accepted only on the TCP connection that owns the active
transfer.

The Server pushes the same selected file independently to each selected,
authenticated Client connection. SC-011 is not implemented by this change.
This sequence is a proposal for review, not an amendment to the common
`protocol-spec.md`.

## Failure and collision behavior

- A short body, wrong terminator, or digest mismatch is a failed transfer.
- The Client writes to a temporary file in the student's `DeBai` directory and
  removes it on failure.
- If the final destination already exists, the Client rejects this transfer,
  drains the declared body to keep the TCP stream aligned, and preserves the
  existing file.
- An invalid file name or destination is rejected; no path outside the
  authenticated student's `DeBai` directory is written.

The collision rule is temporary and intentionally limited to SC-010. It needs
review before integration.
