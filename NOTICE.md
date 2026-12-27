# Notices

## The "Hey Felix" wake-word model

These files are in `app/src/main/assets/wake/`. They have their own licences and aren't under the AGPL.
This notice is pending review by a licensing expert.

Files: hey_felix_v6e.onnx (Saidia's classifier), melspectrogram.onnx, embedding_model.onnx.

### Feature models (melspectrogram.onnx, embedding_model.onnx)
From the openWakeWord project (https://github.com/dscripka/openWakeWord), Copyright David Scripka, code licensed
Apache-2.0. embedding_model.onnx is a conversion of Google's "speech_embedding" model
(https://www.kaggle.com/models/google/speech-embedding, licence shown there: Apache 2.0); melspectrogram.onnx is
openWakeWord's ONNX implementation of that model's mel-spectrogram front end. Licensed under the Apache License 2.0
([docs/licences/Apache-2.0.txt](docs/licences/Apache-2.0.txt)).

openWakeWord's README says that "all of the included pre-trained models" are under CC BY-NC-SA 4.0 "due to the
inclusion of datasets with unknown or restrictive licensing as part of the training data". We read that as covering its own trained wake-word models, such as "hey jarvis",
and none of those is included or used here. We don't read it as covering these two feature models, which come from
Google's Apache-2.0 model. This reading is also pending review by a licensing expert.

### Classifier (hey_felix_v6e.onnx)
Trained by Saidia with openWakeWord's training code (Apache-2.0) only on synthetic speech and openly licensed audio:
- Synthetic speech made with Piper (piper-tts 1.9.2, GPL-3.0; used as a tool, not distributed) and voices from rhasspy/piper-voices:
  - en_US-libritts-high: LibriTTS (Zen et al., 2019, https://www.openslr.org/60/), CC BY 4.0;
  - en_US-ljspeech-high: LJ Speech (Keith Ito), public domain;
  - af_ZA/xh_ZA/st_ZA/tn_ZA-google-medium: "High quality TTS data for four South African languages"
    (van Niekerk et al., 2017, https://openslr.org/32/), CC BY-SA 4.0; base voice from Hi-Fi TTS
    (Bakhturina, Lavrukhin, Ginsburg, Zhang, 2021, https://openslr.org/109/), CC BY 4.0;
  - es_ES-davefx-medium, it_IT-paola-medium: OHF-Voice voice-datasets, CC0; it_IT base voice from Hi-Fi TTS, CC BY 4.0.
- LibriSpeech (Panayotov, Chen, Povey, Khudanpur, ICASSP 2015, https://www.openslr.org/12/), CC BY 4.0.
- MUSAN (Snyder, Chen, Povey, 2015, arXiv:1510.08484, https://www.openslr.org/17/), CC BY 4.0; only recordings
  whose own licence is public domain, CC0 or CC BY were used. Per-recording credits: [docs/MUSAN-attribution.tsv](docs/MUSAN-attribution.tsv).
- Room responses simulated with pyroomacoustics (MIT).
Because CC BY-SA 4.0 speech data contributed (through the four South African voices), hey_felix_v6e.onnx is offered
under CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/).
