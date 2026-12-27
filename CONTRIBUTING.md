# Contributing

Thank you for helping. For anything bigger than a small fix, please open an issue first.

## Before you send a change

- Run `./gradlew :app:testDebugUnitTest`. All tests should pass. Add one for what you changed.
- Say which phone and Android version you tried it on, or that you only ran the tests.
- Say so clearly if you change `tools/prompt.md`, the safety rules, or what leaves the phone.

## Keep private things out

- No keys, tokens or passwords.
- No real names, phone numbers, email addresses, messages, screenshots or voice recordings. This
  includes bug reports: a saved run can hold other people's messages.
- In tests, use made-up names, `example.com` addresses, and phone numbers reserved for fiction, such
  as `+1 202 555 0100` to `0199` or `+44 7700 900000` to `900999`.

## Comments

- Say what the code does and why, in plain words, for someone who wasn't there.
- Don't name people, conversations or whose phone it was. "Some Samsung phones hide this row" is
  useful; "seen on Sam's phone" isn't.

## Licence and sign-off

There's no contributor agreement to sign, and you keep the copyright in your work. You share it under
this project's licence: the GNU Affero General Public License, version 3 or any later version (see
[LICENSE](LICENSE)), with the README's additional permission for Google's sign-in libraries.

Each commit needs a sign-off. With it, you certify the Developer Certificate of Origin below: in short,
that you wrote the change or have the right to share it under this licence. Add it with `-s`:

```sh
git commit -s
```

That puts this line at the end of the commit message, from your git settings:

```
Signed-off-by: Your Name <you@example.com>
```

The name and email in it will be public, and stay in the project's history. If you forgot it on your
last commit, run `git commit --amend -s`.

### Developer Certificate of Origin 1.1

From <https://developercertificate.org>, word for word:

```
Developer Certificate of Origin
Version 1.1

Copyright (C) 2004, 2006 The Linux Foundation and its contributors.

Everyone is permitted to copy and distribute verbatim copies of this
license document, but changing it is not allowed.


Developer's Certificate of Origin 1.1

By making a contribution to this project, I certify that:

(a) The contribution was created in whole or in part by me and I
    have the right to submit it under the open source license
    indicated in the file; or

(b) The contribution is based upon previous work that, to the best
    of my knowledge, is covered under an appropriate open source
    license and I have the right under that license to submit that
    work with modifications, whether created in whole or in part
    by me, under the same open source license (unless I am
    permitted to submit under a different license), as indicated
    in the file; or

(c) The contribution was provided directly to me by some other
    person who certified (a), (b) or (c) and I have not modified
    it.

(d) I understand and agree that this project and the contribution
    are public and that a record of the contribution (including all
    personal information I submit with it, including my sign-off) is
    maintained indefinitely and may be redistributed consistent with
    this project or the open source license(s) involved.
```
