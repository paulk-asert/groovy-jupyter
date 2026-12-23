# SPDX-License-Identifier: Apache-2.0
#
# The random forest that iris-tribuo.ipynb loads: trained with scikit-learn on the flowers that the notebook
# trains on, and saved as ONNX. To make it again, run the notebook's cells up to the one that writes
# training.csv, and then, in this directory:
#
#   uv run --no-project --with scikit-learn,skl2onnx,pandas,packaging python forest.py
import numpy as np
import pandas as pd
from skl2onnx import to_onnx
from sklearn.ensemble import RandomForestClassifier

flowers = pd.read_csv('training.csv')
species = flowers.pop('Class')
forest = RandomForestClassifier(50, random_state=1).fit(flowers.to_numpy(np.float32), species.astype('category').cat.codes)

model = to_onnx(forest, flowers.to_numpy(np.float32)[:1], options={'zipmap': False})
with open('forest.onnx', 'wb') as file:
    file.write(model.SerializeToString())
