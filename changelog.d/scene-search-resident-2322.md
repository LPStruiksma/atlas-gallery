type: improvement
- Scene search reads a copy of the photo index kept in a memory-mapped file, in one pass, instead of paging through the database for every query. Indexing new photos and library changes are read again key by key, so the copy is rebuilt only when the whole catalogue is rewritten.
