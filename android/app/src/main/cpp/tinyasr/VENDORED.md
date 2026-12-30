Vendored from https://github.com/dkaraush/tinyasr at commit
c2e03f26442ab2e4b9e14c3919a85eede2f86d84 (Apache-2.0, see LICENSE).

Only `src/`, `include/`, `Cargo.toml`, `LICENSE` and `README.md` are included; the upstream `models/` files are not
in the repository and are downloaded on demand by the app from that commit. The upstream Cargo package has no
dependencies and no `build.rs`. `Cargo.toml` only gained an empty `[workspace]` table so Cargo treats this copy as
standalone inside Hex's outer Cargo workspace.
