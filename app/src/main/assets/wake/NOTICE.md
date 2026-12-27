# The "Hey Felix" wake-word model: licences

These files are not under the app's own licence.

- `hey_felix_v6e.onnx`: Saidia's classifier, offered under CC BY-SA 4.0
  (https://creativecommons.org/licenses/by-sa/4.0/). Trained with openWakeWord's training code
  (Apache-2.0) only on synthetic speech and openly licensed audio; some of the voices' data is
  CC BY-SA 4.0. The full credits are in the repository's NOTICE.
- `melspectrogram.onnx`, `embedding_model.onnx`: from the openWakeWord project
  (https://github.com/dscripka/openWakeWord, Copyright David Scripka), Apache License 2.0.
  `embedding_model.onnx` is a conversion of Google's "speech_embedding" model (Apache 2.0).
- `format.json`: the numbers that tie them together (threshold, timings).

This notice is pending review by a licensing expert.
