# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

"""Runs a notebook, without changing it, and checks that its cells give the outputs saved in it.

python check.py <notebook> <kernel>
"""
import os
import re
import sys
from pathlib import Path

import nbformat
from nbclient import NotebookClient


def outputs(cell):
    """What a cell shows, without what may differ: its number, logging on stderr, and what the kernel downloaded."""
    shown = []
    for output in cell.get('outputs', []):
        if output.output_type == 'error':
            shown.append(('error', f'{output.ename}: {output.evalue}'))
        elif output.output_type == 'stream':
            if output.name == 'stdout':
                shown.append(('stdout', output.text))
        elif not re.match(r'Downloaded \d+ files? in ', output.data.get('text/plain', '')):
            shown += sorted(output.data.items())
    port = os.environ.get('SPARK_REMOTE', '').rpartition(':')[2] or '15002'
    return [(kind, str(value).replace(f'localhost:{port}', 'localhost:15002')) for kind, value in shown]


path = Path(sys.argv[1])
notebook = nbformat.read(path, 4)
saved = [outputs(cell) for cell in notebook.cells]
if not any(saved):
    sys.exit(f'{path} has no saved outputs to check')
# after an error, later cells would only fail because of it
client = NotebookClient(notebook, kernel_name=sys.argv[2], timeout=300, resources={'metadata': {'path': str(path.parent)}})
failure = None
try:
    client.execute()
except Exception as e:
    failure = e

wrong = 0
for number, (cell, before) in enumerate(zip(notebook.cells, saved), 1):
    if cell.cell_type != 'code':
        continue
    after = outputs(cell)
    print(f"{'ok     ' if after == before else 'DIFFERS'} cell {number}: {cell.source.strip().splitlines()[0]}")
    if after != before:
        wrong += 1
        print(f'  saved: {before}\n  now:   {after}')
    if failure and any(kind == 'error' for kind, _ in after):
        break
if failure or wrong:
    sys.exit(f'{path.name}: {failure or f"{wrong} of its cells gave something else"}')
print(f'{path.name}: every cell gives the output saved in the notebook')
