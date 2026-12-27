# Third-party notices

The MIT license in `LICENSE` applies to the original application source and
documentation in this repository. It does not replace the terms that apply to
third-party components.

## Gradle Wrapper

`gradle/wrapper/gradle-wrapper.jar` is part of Gradle and is licensed under
the Apache License, Version 2.0. The wrapper JAR contains its license text at
`META-INF/LICENSE`. The Gradle distribution and Android Gradle Plugin are
downloaded separately during builds and remain subject to their own licenses.

## ISRG Root X1 certificate

`app/src/main/res/raw/isrg_root_x1.pem` contains the ISRG Root X1 public
certificate, published by the Internet Security Research Group (ISRG) for
certificate-chain validation. It is included as a trust anchor for legacy
Android compatibility. This project does not claim ownership of the
certificate or purport to relicense it.

Source: [Let's Encrypt certificate hierarchy](https://letsencrypt.org/certificates/)
