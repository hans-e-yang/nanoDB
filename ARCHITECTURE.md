# NanoDB Architecture

NanoDB is an embedded database written in Java: the backend runs in the same JVM as the application, and rows are plain Java `Map<String, Object>` values. The CLI and ORM are the two shipped interfaces; both are built on the direct Java API. This document explains how the four main pieces fit together:

| Layer | Responsibility | Key classes |
|---|---|---|
| **Pager** | Fixed-size pages, differential WAL, doublewrite, crash recovery | `PageIO`, `Page`, `PageAllocator`, `Transaction`, `WalWriter`, `DoubleWrite`, `SyncService`, `RecoveryService` |
| **B+Tree** | Store rows in key order and answer range queries | `BPlusTreeTable`, `BTreeCursor`, `LeafNode`, `InternalNode`, `Ranges`, `Range` |
| **DB** | Catalog tables, open/drop them, expose transactions | `Database`, `Db`, `TableFactory`, `TableDefinition`, `TableKind` |
| **ORM** | Map Java classes to tables and rows | `NanoDb`, `Table<T>`, `ClassToDataType`, `ClassMapSerializer` |

The CLI (`Main`, `StatementParser`, `Executor`) and the ORM are the two shipped frontends. Both sit over the embedded Java API (`Db`/`Database` plus `InternalTable`), which applications can also use directly.

```text
CLI (Main/Executor) ──────────┐
Embedded (Db/InternalTable) ──┼──> Db / Database ──> InternalTable ──> Pager (PageIO) ──> .db + .wal + .dblwr
ORM (NanoDb) ─────────────────┘                       ├─ BPlusTreeTable
                                                      └─ HeapTable
```

---

## 1. Pager (v2)

The pager owns everything below a table: page identity, allocation, caching, transactions, logging, and crash recovery. Tables never touch the file directly; they only call `Pager.readPage`, `createPage`, `deletePage`, and transaction methods.

### 1.1 File layout

A database uses three files:

| File | Purpose |
|---|---|
| `name.db` | 4096-byte header followed by fixed-size pages |
| `name.wal` | Append-only redo log of page byte-range diffs |
| `name.dblwr` | Doublewrite journal of full page images used during sync |

The header (`PageHeader`) is:

```text
offset 0   magic "NANODB\0\0"
offset 8   u32 format version (currently 1)
offset 12  u32 page size (minimum 4096)
offset 16  reserved, zero-filled to 4096 bytes
```

Page `id` lives at byte offset `HEADER_SIZE + id * pageSize`. Page size is fixed for the life of the file; when an existing file is opened, the stored page size wins.

`PageIO` takes an exclusive `FileChannel.tryLock()` on open, so a second process (or a second `PageIO` in the same JVM) cannot open the same database.

### 1.2 Page allocation

`PageAllocator` is a bitmap allocator. Each bitmap page covers `pageSize * 8` page ids:

- Page `0` is the first bitmap page.
- Bit `0` of a bitmap page means "this bitmap page is itself allocated".
- Bit `1` of the first bitmap is the first page the allocator hands out, so the initial data page id is `1`.
- Every subsequent bitmap page sits at the start of its own chunk: `0`, `pageSize*8`, `2*pageSize*8`, ...

`createPage()` scans the loaded bitmaps for the first zero bit, sets it, and returns that page. If every loaded bitmap is full, the first page of the next chunk becomes a new bitmap page and the page after it is returned.

`deletePage(id)` clears the bit. It is a no-op for pages in ranges that were never allocated, and it rejects bitmap pages. A deleted page's bytes remain on disk until overwritten; only the allocation bit makes it inaccessible.

### 1.3 Pages and undo images

`Page` wraps an array-backed `ByteBuffer` and a cursor. Reads and writes can use either the cursor or an absolute offset, and `DataType` objects handle serialization.

Every mutating call records a **before-image** of the bytes it is about to overwrite:

- `writeBytes`, `write`, `writeByte`, `writeBit`, and `moveBytes` all call `dirtied(offset, length)` first.
- The undo entries support both rollback and WAL diff generation.
- `mergedPending()` merges the recorded ranges into sorted, disjoint, non-adjacent ranges.
- `commit()` clears the undo list once those bytes are durable in the WAL.
- `revert()` restores the before-images newest-first.

`moveBytes` is overlap-safe and used heavily by node inserts/removes to shift entries within a page.

### 1.4 Transactions

`Transaction` is a thin view over `PageIO`:

- Only one transaction is active at a time.
- `begin()` increments a depth counter; nested opens join the outer transaction.
- It stores the set of pages whose first write happened in this transaction.
- `commit()` at depth 1 appends the pending pages to the WAL, marks them dirty in the cache, and clears the transaction. Nested commits only decrement the depth.
- `rollback()` reverts every pending page and restores the allocator's bitmap count, which undoes bitmap pages created by the failed transaction.
- NanoDB is single-reader/single-writer: reads and writes are fully serialized through one active transaction per pager. There is no MVCC, and an exclusive file lock at open allows one process per database.
- It is single-thread only: `PageIO`, `Transaction`, `PageCache`, `Database`, and the ORM are unsynchronized and **not thread-safe**. Callers must serialize access.

Tables, `TableFactory`, `Db`, and `NanoDb` open a transaction around every public operation, so a top-level operation commits and a nested operation joins it. The only public entry points are `Pager.transaction(Function)` and `Pager.runTransaction(Consumer)`, which pair `begin()` with `commit()` or `rollback()`.

### 1.5 Page cache

`PageCache` keeps two maps:

- **Dirty pages**: committed but not yet written to the data file.
- **Clean pages**: an LRU `LinkedHashMap`, capped at 1024 entries.

`readPage(id)` checks, in order: the active transaction's pending pages, the cache, the file, then a zero-filled virtual page for ids past the end of the file. Virtual pages only become durable on `sync()`.

### 1.6 Differential write-ahead log

`WalWriter` appends one record per transaction. The log is **differential**: it stores only the byte ranges that changed, not a full page image. A transaction that updates one 4-byte counter writes one small diff; a transaction that creates a page stores only the ranges touched by that page's writes. This keeps the WAL compact while still allowing exact redo.

A record is:

```text
u32 pagesCount
pages[]:
  u32 pageId
  u8  isVirtual
  u32 diffsCount
  diffs[]:
    u32 offset
    u32 length
    u8[length] value
u32 crc32    over pagesCount and every page/diff entry
```

The record is built in one reusable direct buffer and written with a single channel write. `read()` maps the WAL, parses records, and stops at the first incomplete record or CRC mismatch, so a torn tail is ignored during recovery.

`commit` orders the WAL record **before** any data-page write, which is what makes recovery possible. Note that a normal commit does not force the WAL; forcing happens on `sync()`. A transaction is therefore logically committed when its record is appended, but only durable after a sync. `PageIO` triggers an internal sync automatically when the WAL reaches 16 MiB, and `close()` syncs before releasing the file.

This is the same durability contract as SQLite's WAL `synchronous=NORMAL` mode: a committed transaction survives a process crash (the OS page cache holds the WAL record and recovery replays it), but a power loss before a sync can lose recent commits.

### 1.7 Sync and the doublewrite journal

`sync()` is only legal between transactions. `SyncService` performs the following sequence:

1. Force the WAL.
2. Write full images of dirty pages to `.dblwr` and force it.
3. Write the dirty pages to their real `.db` offsets.
4. Force the data file.
5. Clear `.dblwr` and truncate the WAL.
6. Move the pages from the dirty set to the clean LRU cache.

The doublewrite file exists because a page write can tear. Each slot is `u32 pageId` plus one full page image, with a CRC trailer over the whole file. 

#### Virtual Page Doublewrite skip optimization
Virtual pages are not written into doublewrite because their base data is zero-filled. Therefore, recovery doesn't need to read their data off the disk.
This optimization skips an extra write for heavy appends and inserts causing new pages.
The tradeoff is that this means that WAL is always more updated than the doublewrite file, because WAL contains both information on existing and new pages 
meanwhile the doublewrite file only contains the most updated copy of existing pages in the .db file. 
This means that the WAL file must be truncated only after the doublewrite file is deleted so that the recovery always has the most updated information.
This also means that the WAL entries must be idempotent, otherwise if a crash occurs between the doublewrite clear and WAL truncation, WAL will replay over the
disk pages.

### 1.8 Recovery

`RecoveryService` runs during `PageIO` construction, before normal paging starts:

1. Read the doublewrite map.
2. Parse every committed WAL record and replay its diffs, mainly to recreate the state of the dirty pages for both existing and virtual.
3. If the doublewrite was non-empty (meaning that all existing dirty pages have been persisted), write every recovered page to the data file, force, and clear the journal.
4. Otherwise, mark WAL-recovered pages dirty and run the normal sync path.

#### Why replay is safe

WAL records are **idempotent**. A diff is an absolute offset plus the after-image bytes, not an operation such as "increment" or "append", so applying the same record twice produces exactly the same page contents as applying it once. That makes replay safe over:

- a recovery attempt that was itself interrupted and is run again;
- a page whose WAL record had already been applied before the crash.

The doublewrite journal prevents torn pages. `SyncService` writes and **forces the entire journal before it writes any data page**, and `DoubleWrite.read()` returns an empty map unless the file length and CRC are valid. So the journal is effectively either a complete set of full page images or absent:

| Crash point | What recovery sees |
|---|---|
| While writing `.dblwr` | No data page has been touched yet. The incomplete journal fails its CRC check, is ignored, and WAL replay runs over the last consistent data file. |
| While writing `.db` | The journal is complete and valid. Its full images replace the torn data pages, so recovery never reads a half-written page. |
| After `.db` is forced, before the journal is cleared | Both copies are valid. Replaying the WAL over the already-correct images is redundant, but harmless. |

In short: **idempotent WAL replay handles partially applied changes; the doublewrite journal ensures a torn data page is never the only copy.**

### 1.9 Pager v1

`org.nanodb.internal.pager.v1` is the earlier, simpler pager (`Pager`, `FilePager`, `SimpleMapPager`). It exposes `getPage/updatePage` over `byte[]` and has no WAL, doublewrite, or transaction machinery. The current `Database` uses v2 exclusively; v1 remains for its tests and for comparison.

---

## 2. B+Tree

A table is one of two storage implementations, selected when it is created:

| Kind | Code | Use | Implementation |
|---|---|---|---|
| `HEAP` | 1 | No primary key | `HeapTable`: a linked list of pages filled with rows |
| `BTREE` | 2 | Primary key defined | `BPlusTreeTable`: a B+tree keyed by one column |

`Database.createTable` chooses `HEAP` when `keyColumn == null`, otherwise `BTREE`. The catalog stores only the kind code; the key column name lives in the tree's own header.

### 2.1 Shape of the tree

Rows live only in leaves. Internal nodes hold separator keys and child pointers, forming the index. All leaves are at the same depth, and reading every leaf left-to-right yields rows in ascending key order.

```text
                         ┌───────────────────────────┐
                         │ root InternalNode         │
                         │ firstChild │ sep │ child  │
                         └─────────────┬─────────────┘
              ┌────────────────────────┴────────────────────────┐
              ▼                                                  ▼
      ┌───────────────┐                                ┌───────────────┐
      │ InternalNode  │                                │ InternalNode  │
      │ sep / children│                                │ sep / children│
      └───┬───────┬───┘                                └───┬───────┬───┘
          ▼       ▼                                        ▼       ▼
      ┌───────┐ ┌───────┐                            ┌───────┐ ┌───────┐
      │ Leaf  │ │ Leaf  │                            │ Leaf  │ │ Leaf  │
      │ rows  │ │ rows  │                            │ rows  │ │ rows  │
      └───────┘ └───────┘                            └───────┘ └───────┘

keys increase ───────────────────────────────────────────────────────────────▶
```

Inside an internal node, the first pointer lives in the header and the rest follow their separators:

```text
firstChild ── sep[0] ── child[1] ── sep[1] ── child[2] ── ...

child[0] < sep[0] <= child[1] < sep[1] <= child[2] ...
```

Leaves have **no sibling pointers**. The cursor stack is what makes the leaves look like one ordered list.

### 2.2 File responsibilities

| File | Responsibility |
|---|---|
| `BPlusTreeTable.java` | The table façade. Owns the schema, key column, header and root. Implements select/insert/update/delete/clear, drives the cursors, propagates splits, and updates the root id. Everything above this file sees a normal table. |
| `BPlusTreeHeader.java` | Reads and writes the table's starting page: root page id and key column name. This page id is the table's stable identity. |
| `BTreeNode.java` | Shared node base. Owns the 16-byte node header, kind dispatch in `open()`, key-column resolution, `Comparable` key comparison, and absolute byte helpers. |
| `LeafNode.java` | Low-level byte layout for a leaf. Reads/writes whole rows, finds the key inside a row, shifts rows on insert/remove, splits at the median, and reports capacity. No traversal logic. |
| `InternalNode.java` | Low-level byte layout for an internal node. Reads/writes separators and child pointers, shifts entries on insert, splits by promoting the median, and reports capacity. No traversal logic. |
| `LeafNodeCursor.java` | A scan over one leaf. `next` advances to the next row, and `next(condition)` advances to the next matching row. Also provides in-place seek, update, delete, and insert. |
| `InternalNodeCursor.java` | A scan over one internal node's children. Advances until a child's page-id range overlaps the requested key range, skipping children that cannot match. |
| `BTreeCursor.java` | The DFS stack over internal nodes. Returns leaves in ascending key order while skipping subtrees that cannot match, and propagates splits back up to the root. |
| `Range.java` | One interval over keys: finite/infinite bounds, `contains`, `intersect`, `union`, and contiguity. |
| `Ranges.java` | An ordered set of disjoint intervals. Extracts key ranges from a `Condition`, intersects for `AND`, unions for `OR`, complements for `NOT`, and answers `intersects` for cursor pruning. |
| `ExtendedType.java` | A single range bound: a finite value with inclusivity, or negative/positive infinity. Orders finite values against the infinities so ranges can stay open-ended. |

The division of labour is deliberate:

- **Nodes** only know bytes. They can read and write entries but never decide where to walk.
- **Cursors** know one node and an index. They scan and mutate in place, so insert/update/select do not re-walk from the root for every row.
- **`BTreeCursor`** owns the traversal: the DFS path from root to leaf.
- **`BPlusTreeTable`** knows the table. It turns a condition into ranges, drives cursors, applies limits, and handles root changes; `InternalTable` supplies the transaction boundary.

### 2.3 Table header

`BPlusTreeHeader` occupies the table's starting page:

```text
offset 0   u32 root page id (0 means "not initialized")
offset 4   u32 key column name length
offset 8   key column name (UTF-8 bytes)
```

The header page id is the table's stable identity. `BPlusTreeTable.create` allocates a header page; `createAt` is used for the metadata table, whose header is pinned to the pager's initial page `1`.

### 2.4 Node layout

Both node kinds share a 16-byte header:

```text
offset  0   u8    kind         1 = leaf, 2 = internal
offset  1   u8    reserved
offset  2   u16   count        number of entries
offset  4   u32   reserved     formerly the leaf sibling link
offset  8   u32   firstChild   internal only
offset 12   u32   reserved
```

Rows are fixed-size because every `DataType` has a fixed `byteSize()`. That makes entries fixed-stride: slot `i` is always `HEADER_SIZE + i * entrySize`.

**Leaf node** — stores whole rows end-to-end:

```text
entry i at 16 + i * rowSize
```

The key is not duplicated; it is read from the key column's offset inside the row. `LeafNode` writes rows with `writeRow` and shifts them with the page's overlap-safe `moveBytes`.

**Internal node** — stores separators and child pointers:

```text
firstChild ── sep[0] ── child[1] ── sep[1] ── child[2] ── ...

entry i at 16 + i * (keySize + 4)
  key      (keySize bytes)
  child    (u32)
```

An internal node with `count` entries has `count + 1` children; `child(0)` lives in the header. Capacity is `(pageSize - 16) / entrySize` for each node kind.

### 2.5 Cursors: scanning without leaving the page

Cursors sit between the byte-oriented nodes and the table. They keep a page and a position, so callers can walk rows and mutate them **in place** without descending from the root again.

- `LeafNodeCursor` scans one leaf. `next()` advances to the next row, while `next(condition)` advances to the next row that satisfies the condition. It also supports in-place seek, update, delete, and insert.
- `InternalNodeCursor` scans one internal node's children. It advances until a child's page-id range overlaps the requested key range, so children that cannot match are skipped.

`BTreeCursor` is the DFS stack over internal nodes. It starts at the root with an unbounded span, descends only into children whose spans intersect the query, and returns leaves in ascending key order. That lets `BPlusTreeTable` treat the tree as one ordered list of rows, while the index skips whole leaves that cannot match. The tree cursor does not evaluate row conditions — the leaf cursor does.

`Ranges.fromCondition` turns a condition into key intervals: `=` is a point, `AND` intersects, `OR` unions, and `NOT` complements when the condition is purely on the key. `LIKE` and comparisons on other columns become the unbound range and are filtered row by row.

### 2.6 CRUD

- **Select**: build `Ranges` from the condition, open a `BTreeCursor`, and for each returned leaf call `next(condition)` until the limit is reached. Because the DFS returns leaves in key order, the result is already sorted.
- **Insert**: sort the batch by key. Descend to the leaf containing the key, `seek` to reject duplicates, and `insert` the row. If the leaf splits, `BTreeCursor.split` inserts the separator into each ancestor; a root split allocates a new root above the old one and updates the header. The cursor is recreated after a split because the DFS path was consumed.
- **Update**: drive the cursor to candidate leaves and call `nextUpdate`. It evaluates the condition against the old row, applies the function, rejects any change to the key, and writes the whole row back in place. Changing a key requires delete + reinsert.
- **Delete**: drive the cursor and call `nextDelete`. It removes matching rows by shifting later rows left and decrements the count. **Empty leaves are not reclaimed** — there is no merge, rebalance, or unlink yet, so the leaf stays in the tree and simply yields no rows.
- **Clear**: `BPlusTreeTable.clearInternal` frees every child page recursively and reinitializes the root, keeping the header page allocated.

### 2.7 Current limits

- One key column, compared with `Comparable`; composite keys are not supported.
- All rows in a table have the same fixed byte size, so variable-length values are stored as fixed maximum-length fields.
- No sibling links; sequential scans rely on the parent path.
- No deletion rebalancing, merge, or empty-leaf reclamation.
- `LIKE` cannot prune the tree.
- An update cannot change the key.

---

## 3. Database and catalog

`Db` is the abstract database API: create/drop tables, look up tables and schemas, expose transactions. `Database` is the concrete implementation backed by one pager.

### 3.1 The metadata table

Every database contains a hidden table keyed by table name. It is a B+tree whose header is pinned to page `1`, the pager's first data page, so it is always findable without a catalog lookup. Its schema is:

| Field | Type | Meaning |
|---|---|---|
| `n` | `VarCharType(64)` | table name |
| `p` | `Int32Type` | page id of the table's header/starting page |
| `d` | `BytesType(1024)` | serialized table schema |
| `t` | `Int32Type` | storage kind (1 = heap, 2 = btree) |

On construction, `Database` opens or creates this table, then `loadTables()` selects every metadata row, deserializes the schema, and asks `TableFactory` to open the table. Duplicate table names raise `TableFileCorruptedException`.

### 3.2 Table lifecycle

`createTable(name, schema, keyColumn)` runs as one transaction:

1. Reject an existing name.
2. Pick `HEAP` if there is no key, otherwise `BTREE`.
3. Create the physical table (`HeapTable` or `BPlusTreeTable`).
4. Insert a metadata row pointing at the new table's starting page.
5. Add it to the in-memory `tables` map.

`dropTable(name)` clears the physical table, deletes the metadata row where `n` equals the name, and removes it from the map — also as one transaction.

`TableFactory` centralizes the kind switch, so the two implementations are selected in exactly one place. It also opens its own transaction around the physical-table construction in `createNew` and `getOrCreateInitial`, which is what makes allocating the table's header/root pages atomic when the factory is used on its own. `Database`'s outer transaction then extends that unit to include the metadata row.

### 3.3 Schema serialization

A schema is a `StructType`: an ordered list of `(column name, DataType)` pairs. `DataTypeSerializer` encodes it recursively with one-character tags:

| Tag | Type | Extra fields |
|---|---|---|
| `i` | `Int32Type` | — |
| `d` | `DateType` | — |
| `B` | `BooleanType` | — |
| `v` | `VarCharType` | length |
| `b` | `BytesType` | length |
| `a` | `ArrayType` | element count, element type |
| `s` | `StructType` | field count, then name + type per field |

This is the format stored in the metadata table's `d` column.

### 3.4 Transactions across layers (#Todo wire tranasctions up the pager)

Every public layer opens a transaction over the same pager:

| Layer | Entry point | Scope |
|---|---|---|
| ORM | `NanoDb.transaction` / `runTransaction` | application-defined group of operations |
| DB | `Db.transaction` / `runTransaction` | application/CLI-defined group |
| Catalog | `Database.createTable` / `dropTable` | one table plus its metadata row |
| Factory | `TableFactory.createNew` / `getOrCreateInitial` | physical table allocation |
| Table | `InternalTable.select/insert/update/delete/clear` | one public CRUD call |

All of them ultimately call `Pager.transaction(Function)` or `Pager.runTransaction(Consumer)`, which pair `begin()` with `commit()` or `rollback()`.

Because `Transaction.begin()` increments a depth, any nesting joins the outermost transaction: inner commits only decrement the depth, and only the outer commit appends the WAL record. The transaction is flat — there are no savepoints — so an exception at any level rolls back the whole transaction. In-memory structures such as `Database.tables` are updated only after their work succeeds, so there is no separate reload step.

### 3.5 Row model

A row is a `Map<String, Object>`, with keys matching schema column names. `StructType` serializes by walking the fields in order, so the map order is irrelevant and the byte layout is stable.

`Condition` is a sealed tree of `And`, `Or`, `Not`, `Comparison`, and `Boolean` nodes. `ConditionEvaluator` resolves dotted paths such as `address.city` or `tags.0` and compares values via `Comparable`.

---

## 4. ORM

The ORM turns `BaseModel` subclasses into tables. `BaseModel` is an empty marker class; its only job is to stop users from mapping arbitrary Java types.

### 4.1 Schema inference and migrations

`NanoDb` is meant to be subclassed. In its constructor it scans the subclass's declared fields:

- Fields annotated with `@Ignore` are skipped.
- Only fields of type `Table` are considered.
- The table name is the Java field name.
- The model class comes from the field's generic argument; it must extend `BaseModel`.
- `ClassToDataType` derives a `StructType` from the model's declared fields, sorted by name so the order is stable.
- `@PrimaryKey` selects the key column; at most one is allowed.

For each table, the constructor compares the inferred schema and key with the stored ones. If either changed, it **drops and recreates the table** (destructive auto-migration). It also drops any stored table whose field no longer exists in the class. Tables are then wrapped in `org.nanodb.orm.Table<T>` objects and injected into the fields.

### 4.2 Type mapping

| Java field type | NanoDB type |
|---|---|
| `int` / `Integer` | `Int32Type` |
| `boolean` / `Boolean` | `BooleanType` |
| `String` | `VarCharType` (`@MaximumLength`, default length otherwise) |
| `byte[]` | `BytesType` (`@MaximumLength`) |
| `Date` | `DateType` |
| `List<T>` | `ArrayType<T>` |
| `BaseModel` subclass | nested `StructType` |

The ORM does not support nulls: `Table<T>` converts nulls to type-appropriate defaults (empty string, zero, epoch date, `false`, empty array, empty list, or a fully default nested map) before writing.

### 4.3 Row conversion

`ClassMapSerializer<T>` handles reflection and mapping `Map<String, Object>` objects used by the database into custom objects defined by the user:

- `deserialize(T)` → `Map<String, Object>` by reading declared fields (skipping synthetic fields).
- `serialize(Map)` → `T` by constructing the model with its no-argument constructor and setting fields reflectively.
- Nested `BaseModel` fields recurse into nested maps.

Models therefore need a no-argument constructor, otherwise the serializer cannot create the object in Runtime.

### 4.4 The typed table

`org.nanodb.orm.Table<T>` extends the untyped `org.nanodb.utils.Table<T>` and adapts each operation:

- `select` maps backend rows to model instances.
- `insert` maps models to rows and fills nulls with defaults.
- `update` wraps the user's `Function<T, T>` so the backend still sees a map function.
- `delete` and `clear` pass through.

`utils.Table` also supplies convenience overloads without a limit, and `selectAll()` uses `Condition.TRUE`.

### 4.5 Conditions from Java

Conditions are built with the same sealed `Condition` tree used by the backend:

```java
Condition.Comparison condition =
        new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, 18);
```

The ORM does not parse lambdas or Java source. A lambda in an update function is executed per row, but `WHERE` clauses must be explicit `Condition` objects. This is deliberate: a `Function<Row, Boolean>` could not be converted into B+tree key ranges, whereas the sealed condition tree can.

### 4.6 ORM limits

- Table names come from Java field names, not annotations.
- Column names come from Java field names.
- No composite keys, joins, or relations beyond nested value objects.
- Schema changes are destructive: the table is dropped and recreated.
- Every model needs a no-argument constructor.
- Nulls are not persisted.

---

## Appendix: supporting types

**`DataType<T>`** is a sealed interface (`ArrayType`, `BooleanType`, `BytesType`, `DateType`, `Int32Type`, `StructType`, `VarCharType`) with `fromBytes`, `writeBytes`, and `byteSize`. Because the set is closed, serialization code can use exhaustive pattern matching.

**`StructType`** is the row schema: an ordered list of `(name, DataType)` pairs. It computes field offsets and serializes a whole map in field order.

**`Condition`** is the boolean expression tree described above. It stays pure data; evaluation and key-range extraction are separate passes.

**Pager v1** is retained as a simpler baseline, but all production paths use v2.

---

## Known work in progress

- B+tree leaves are never merged, rebalanced, or unlinked when they become empty.
- Although the WAL records are differential to save space and reduce write amplification in the pager level, the table level operations haven't optimized for this:
    - B+tree updates rewrite the whole row and cannot change the key.
    - Heap table updates rewrite the entire page.
- No secondary indexes; only the primary-key column can prune a scan.
- Single-reader/single-writer and single-thread only: one operation at a time, fully serialized, no MVCC or concurrent readers/writers, and the pager/database are not thread-safe.
- Transactions are flat: nested calls share the outer transaction and an inner rollback unwinds all of it. There are no savepoints.
- The WAL is not forced on every commit, so durability is guaranteed at `sync()`/`close()`/checkpoint rather than at `commit()`.
- The ORM migration strategy is destructive.
- Rows have a fixed byte size; there is no overflow-page support.

## Further reading

- [CLI_USER_GUIDE.md](CLI_USER_GUIDE.md) — command syntax and examples
- [ORM_USER_GUIDE.md](ORM_USER_GUIDE.md) — model definitions and operations
- [COMPILATION_GUIDE.md](COMPILATION_GUIDE.md) — building the JARs
- [db_tutorial](https://cstack.github.io/db_tutorial/) — structural inspiration
