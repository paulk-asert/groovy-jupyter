<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Releasing

A release is a pushed `vX.Y.Z` tag. The
[Release workflow](../.github/workflows/release.yml) builds with
`-PreleaseVersion=X.Y.Z`, runs the tests (JDK 17 and 25) and the licence header check, creates a **draft** GitHub release
with `groovy-jupyter-kernelspec-X.Y.Z.zip`, `groovy-jupyter-kernelspec-groovy7-X.Y.Z.zip` (the same kernel
with Groovy 7, a preview while that's in alpha) and `SHA256SUMS` attached, and
uploads `io.github.paulk-asert:groovy-jupyter:X.Y.Z` (jar, sources, javadoc,
POM, signatures) to a Central Portal **deployment**. Nothing is public until
both are published by hand.

## Maven Central: one-time setup

1. Sign in to [central.sonatype.com](https://central.sonatype.com) with the
   `paulk-asert` GitHub account and check that the `io.github.paulk-asert`
   namespace shows as verified. GitHub sign-in usually verifies it
   automatically. If not, add it under *Namespaces* and follow the
   verification steps (a temporary public repo named after the given key).
2. *Account → Generate User Token*. The token's username and password are
   **not** your login.
3. A signing key, with its public half on a keyserver. Use one dedicated to
   personal GitHub projects (sharing it between them is fine), not an ASF release
   key: the private half is copied to GitHub as a secret, and a leaked ASF key
   could sign fake Apache releases. Keep an offline backup of the key and its
   revocation certificate.

   ```
   gpg --quick-generate-key "Paul King (github releases)" rsa4096 sign 5y
   gpg --list-secret-keys --keyid-format long     # the key id follows the slash on the sec line
   gpg --keyserver keyserver.ubuntu.com --send-keys <key id>
   ```

4. Repository secrets (Settings → Secrets and variables → Actions), e.g. via `gh`
   (on Windows use Git Bash, as PowerShell's pipe can alter the key; if gpg
   prints an error, `gh` may still have saved a bad secret, so rerun it):

   ```
   gh secret set MAVEN_CENTRAL_USERNAME        # token username
   gh secret set MAVEN_CENTRAL_PASSWORD        # token password
   gpg --export-secret-keys --armor <key id> | gh secret set SIGNING_KEY
   gh secret set SIGNING_KEY_PASSWORD          # omit if the key has no passphrase
   ```

Until these exist, a tag still produces the GitHub draft and the Central
step logs a warning and is skipped.

## Checklist

1. **Dependencies.** `./gradlew dependencyUpdates` lists later releases of what the kernel and its build
   use, and of Gradle. Read the comments in `build.gradle` before taking one: the resolver's version has to
   match Groovy's, for instance. `./gradlew profileUpdates` lists later releases of what the profiles grab, and
   `./gradlew notebookUpdates` of what the notebooks do, and those held back, with the reason (kept in
   [profile-updates.gradle](../gradle/profile-updates.gradle)). They only report, and leave out `jupyterlab-test` and
   `spark-connect-test`: check the versions in their `build.gradle` and `requirements.txt` by hand. A profile's file is
   named after its main component's version: give a new version a new file if the old one has been
   released, and rename it if not.
2. **Notebooks.** Install the kernel from `main` with the flags the Spark notebooks list
   (`./gradlew installKernelSpec -PjavaHome=/path/to/jdk25 -PjvmArgs='...'`), then run every
   notebook and save it, so its output comes from the release and its metadata shows the
   released Groovy version:

   ```
   cd notebooks
   for nb in *.ipynb; do
     jupyter nbconvert --to notebook --execute --inplace --ExecutePreprocessor.timeout=1800 \
       --ExecutePreprocessor.record_timing=False "$nb" || echo "FAILED: $nb"
   done
   ```

   `record_timing=False` stops `nbconvert` stamping each cell with the time it ran, so a
   notebook changes only where its output does. A notebook that fails is left as it was. Some
   need something running first, which each says in its opening cell: a Spark Connect server, say,
   or Ollama. `colab-kernel-bootstrap` runs only in Colab, so it always fails here; leave it as it is.

   Four more need care:

   * `butterflies` and `rollercoaster` use the `groovy7` kernel, so install that too (see [Building](building.md#for-groovy-7)).
   * `shapes3d` draws its shapes only on a Mac.
   * `neural-engine` needs an Apple silicon Mac with macOS 27, and two LiteRT-LM servers running. For its third contender, also
     run a jitLLM server, and for its power figures `sh ane/watts.sh`, which asks for your password.
   * `iris-tribuo` shows the full path of its data file. To keep your user name out of it, copy the notebook and the `iris` folder
     somewhere neutral, such as `/tmp/notebooks`, run it there, and copy the notebook back.

   The saved notebooks keep no stderr output, such as Spark's start-up logging. To remove it
   (on files `nbconvert` just wrote, this changes nothing else):

   ```
   python3 - *.ipynb <<'EOF'
   import sys, nbformat
   for name in sys.argv[1:]:
       nb = nbformat.read(name, as_version=4)
       for cell in nb.cells:
           if 'outputs' in cell:
               cell.outputs = [o for o in cell.outputs if o.get('name') != 'stderr']
       nbformat.write(nb, name)
   EOF
   ```

   Running a notebook in JupyterLab also saves a PNG copy of each Vega-Lite chart, which is what
   GitHub shows; running it as above doesn't. To add the copies, with `vl-convert`
   (`pip install vl-convert-python`), which draws Vega-Lite without a browser:

   ```
   python3 - *.ipynb <<'EOF'
   import sys, base64, nbformat, vl_convert
   for name in sys.argv[1:]:
       nb = nbformat.read(name, as_version=4)
       for cell in nb.cells:
           for output in cell.get('outputs', []):
               data = output.get('data', {})
               spec = data.get('application/vnd.vegalite.v5+json')
               if spec and 'image/png' not in data:
                   data['image/png'] = base64.b64encode(vl_convert.vegalite_to_png(spec, scale=1)).decode()
       nbformat.write(nb, name)
   EOF
   ```

   Record the [demos](../demos/README.md) again too, with `groovy demos/record.groovy`, if what they
   show has changed.

   Then check `git diff --stat`, and look over any notebook whose output changed a lot.
3. **Dry run.** Actions → Release → *Run workflow* on `main`. Download the
   `kernelspec` artifact and install it on a machine (or container) that
   has never had the kernel:

   ```
   unzip groovy-jupyter-kernelspec-<version>.zip
   jupyter kernelspec install groovy-jupyter-kernelspec-<version> --user --name groovy
   jupyter console --kernel groovy     # try: 6 * 7, then an @Grab
   ```

   Then the same with the `groovy7` zip and `--name groovy7`.

4. **Tag.** Push `main` as well, or the repo's front page and Binder lag behind
   the tag:

   ```
   git tag -a vX.Y.Z -m "groovy-jupyter X.Y.Z"
   git push origin main vX.Y.Z
   ```

   Don't create the GitHub release yourself: the workflow makes a draft with the
   files attached, and a hand-made one would be a second release without them.

5. **Publish.** On the Central Portal's
   [Deployments](https://central.sonatype.com/publishing/deployments) page,
   wait for the deployment to show *Validated*, then click *Publish*. It
   takes 10–30 minutes to appear on Maven Central. On GitHub, edit the
   draft's generated notes (headline changes, the Groovy and minimum-JDK
   versions, known limitations) and publish it. Tick *pre-release* while the
   version is 0.x if you want it kept out of "latest".
6. **Afterwards.** Bump the default `version` in `build.gradle` to the next
   `-SNAPSHOT`. In [docs/README.md](README.md), link to the docs of the release just made, and name the
   next version. People read `main`'s docs before that's out, so say "from X.Y.Z" of whatever it adds.

## Licensing notes for the zip

Everything in `lib/` has an Apache, MIT or BSD-style licence, except JeroMQ (MPL-2.0). LSP4J, in
the Groovy 7 zip, is offered under EPL-2.0 or the BSD-style Eclipse Distribution License 1.0,
though its POM only names the first. We take the second.

`binaryLegal`, which writes the zip's `LICENSE`, fails if a jar isn't listed, or if a listed jar
holds a licence file or a POM for something else that isn't. Some jars bundle code without either,
so look inside new ones.

For JeroMQ, the zip has the MPL
licence text, and its `LICENSE` says where the source is, which covers MPL's binary-distribution
terms. It's `fr.loghub:jeromq`, a fork by the author of JeroMQ's Unix-socket support, as JeroMQ
itself hasn't released that. If it ever does, prefer its own release.
