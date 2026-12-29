# Third-party code in `galaxyp2p`

`build-deps.sh` downloads these at exact commits and links them statically. No source is stored here.

| Library | Version | Commit | Licence |
| --- | --- | --- | --- |
| [libdatachannel](https://github.com/paullouisageneau/libdatachannel) | v0.25.0 | `af4d275e6a61ba3da7ed83dec8d2edb63f51a2bc` | MPL-2.0 |
| [libjuice](https://github.com/paullouisageneau/libjuice) | submodule | `9924b454794e00237192c799b7d07d9c7b00af2e` | MPL-2.0 |
| [usrsctp](https://github.com/sctplab/usrsctp) | submodule | `6a768c4618ca2442cfda21064075f84ff94c1863` | BSD-3-Clause |
| [plog](https://github.com/SergiusTheBest/plog) | submodule | `94899e0b926ac1b0f4750bfbd495167b4a6ae9ef` | MIT |
| [Mbed TLS](https://github.com/Mbed-TLS/mbedtls) | v3.6.8 (LTS) | `82e69999f91126589a28b70dd75b69fbcabe2711` | Apache-2.0 or GPL-2.0-or-later |
| libc++ and libc++abi (Android only) | NDK 29.0.14206865 | | Apache-2.0 with LLVM exceptions |

Distributing the binary means keeping these notices and offering the MPL-covered source, including
the changes in `patches/`.

## Local changes

- `libjuice-policy.patch`: every local address, socket and remote candidate passes a policy function
  in `glue.c`. Consent expires after 22 seconds instead of 30, as before.
- `libdatachannel-policy.patch`: the WebSocket client verifies against the operating system's roots,
  and on Android resolves the signalling host only to addresses the platform supplied.
