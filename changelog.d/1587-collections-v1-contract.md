type: improvement
- Collections v1 adds standalone JSON goldens and strict import validation: skip future kinds, reject duplicate IDs or malformed entries before ledger changes, and document additive/no-delete semantics.
- When an imported album has the same ID but a different name, the import keeps the local name and reports both names.
