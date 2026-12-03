# Drittanbieter-Modelle und -Bibliotheken

| Komponente | Verwendung | Lizenz |
|---|---|---|
| MobileNet V3 Large Image Embedder (`app/src/main/assets/models/mobilenet_v3_large_embedder.tflite`), Quelle: MediaPipe Model Zoo | Bild-Embeddings für Serien/Duplikate und das persönliche Geschmacksmodell | Apache 2.0 |
| MediaPipe Tasks Vision | Ausführung des Embedders | Apache 2.0 |
| Google ML Kit Face Detection (gebündelt) | Gesichter, Augen offen/geschlossen | ML Kit Terms of Service |
| Gemma 4 E2B (`gemma-4-E2B-it.litertlm`, [litert-community](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm)), **nicht in der APK**, wird auf Wunsch heruntergeladen | Bild-Sprachmodell: Bewertung, Hook, Captions, Hashtags | Apache 2.0 |
| LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android`) | Ausführung des Sprachmodells auf GPU/CPU | Apache 2.0 |
| Gson (über LiteRT-LM) | JSON der Modellantwort lesen | Apache 2.0 |
