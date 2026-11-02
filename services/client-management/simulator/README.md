# Synthetic core-banking source

The synthetic bank for local demonstration, tests and the dev environment, not production banking data or identity assurance. `files.py` writes one transaction CSV per closed 15-minute window, which is how dev feeds the transaction import. `server.py` is the earlier HTTP change stream, kept for one release.

See the [documentation](../../../docs/services/client-management/transaction-simulator.md).
