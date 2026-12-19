-- btree_gist lets a GiST exclusion constraint combine equality on scalar columns
-- (run, seat, slot) with range overlap (&&). It backs the seat_allocation
-- no-overlap constraint introduced in Phase 4 (docs/ARCHITECTURE.md §6.2).
CREATE EXTENSION IF NOT EXISTS btree_gist;
