# OctoEQ TV 0.4.1 — stabilité du niveau et surround facultatif

## Trajet du son

`AudioService` possède les effets natifs et regroupe les écritures sur 16 ms. Une chaîne par session, globale (0) ou annoncée par le lecteur (jamais les deux). L’écran enregistre la courbe en une transaction par geste ou profil. Seules les bandes modifiées sont transmises. Le service invalide les valeurs d’un effet s’il récupère son contrôle, ignore les rappels des anciennes chaînes et ne réécrit pas les forces de basses et de surround à chaque mouvement.

- **Surround** : [Virtualizer Android](https://developer.android.com/reference/android/media/audiofx/Virtualizer) indépendant par session. Précis (`precise_surround`, 0 par défaut) et Compatibilité (`surround`) ont chacun leur consigne. À 0, dans les autres modes, en bypass ou pendant le test, le service détache l’effet. Seul Précis propose Essai TV (`precise_surround_tv`) pour demander le mode enceintes puis, en cas de refus, binaural. L’écran indique le mode signalé par le pilote ou son indisponibilité. Un pilote à intensité fixe permet uniquement marche/arrêt. Une demande refusée n’interrompt pas l’EQ.
- **Précis, Vidéo, Réserve** : dans DynamicsProcessing, pré-EQ seul, pas de compresseur, post-EQ ou limiteur. Gain d’entrée constant (0, 0, −6 dB respectivement). Vérification des canaux après application et une fois 350 ms après la dernière mise à jour. Une seule tentative de restauration par contrôle et signalement en cas de refus. Ce contrôle ne voit que le paramètre d’entrée exposé par l’API, pas le volume de sortie.
- **Android stable** : Equalizer sans BassBoost ni Virtualizer. D’après la [logique LVM](https://android.googlesource.com/platform/frameworks/av/+/b0bcddb/media/libeffects/lvm/wrapper/Bundle/EffectBundle.cpp#722), les contributions des bandes positives peuvent déclencher une correction générale. La marge choisie à la création, typiquement 3 dB, reste identique à plat et pour tous les réglages. Pour une plage native ±15 dB, la plage affichée −12 à +3 dB correspond à −15 à 0 dB natifs. Cette stratégie implique un niveau de référence plus bas et ne remplace pas un préampli large bande.
- **Compatibilité** : Equalizer non décalé avec les deux effets matériels selon disponibilité. Courbes séparées : `linear_band_N`, `fixed_band_N`, `band_N`. Plusieurs sessions de types différents utilisent l’interpolation logarithmique de la courbe du moteur principal.
- **Test volume** : signal à 1 kHz, crête ≈ −30,3 dBFS, stéréo PCM 16 bits, 48 kHz. Pendant 18 s, la courbe temporaire remplace les préférences en mémoire pour la seule session globale, sans écrire de gain dans le stockage. Le témoin filtre les graves puis atténue sa propre fréquence comme contrôle positif. Arrêt à la fermeture du dialogue ou à la mise en pause de l’activité. Il ne mesure pas le son émis et n’enregistre rien.

## Mesure reproductible hors appareil

La [valeur par défaut](https://android.googlesource.com/platform/frameworks/base/+/master/media/java/android/media/audiofx/DynamicsProcessing.java#280) est 10 ms. Le [moteur de référence](https://android.googlesource.com/platform/frameworks/av/+/master/media/libeffects/dynamicsproc/EffectDynamicsProcessing.cpp#233) arrondit le nombre d’échantillons au bloc supérieur de taille puissance de deux. À 48 kHz, cela donne 512 échantillons (93,75 Hz par case) ; une demande de 50 ms donne 4096 échantillons (11,72 Hz par case). Le mode Vidéo demande 24 ms (2048 échantillons à 44,1/48 kHz) et peut laisser davantage de recouvrement dans les deux premières bandes. Une fenêtre plus longue peut ajouter de la latence ; le pilote peut ignorer la préférence.

Mesures de l’EQ seul, surround coupé. Le [banc C++](tools/audio/probe.cpp) exécute directement le DSP Android libre, compilé pour l’hôte. Six fichiers sources du [dossier dsp épinglé](https://github.com/LineageOS/android_frameworks_av/tree/10af8668d9e87c0f07a7840378a8af4b7abce6fb/media/libeffects/dynamicsproc/dsp) : DPBase.cpp/.h, DPFrequency.cpp/.h, RDsp.h, SHCircularBuffer.h. Seuls les en-têtes de journalisation Android sont remplacés sur l’hôte. Avec Python 3, g++ et Eigen 3 :

```sh
python3 tools/audio/check.py /chemin/vers/dsp --eigen /usr/include/eigen3
```

Le script lit les fréquences, coupures et paramètres dans AudioPolicy.kt. Pour chaque bande, un même traitement stéréo reçoit les dix sinus simultanés, amplitude 0,025 chacun, déphasés entre canaux. Chaque étape (0 → +3 → −3 → 0 dB) dure deux secondes. Mesure par projection sur chaque fréquence pendant la seconde finale. Résultats absolus maximaux en dB, sur les deux canaux et les dix réglages :

| Hz | Fenêtre demandée | Entrée | Variation des autres centres | Erreur sur la cible | Écart après retour |
| --- | ---: | ---: | ---: | ---: | ---: |
| 48 000 | 10 ms (0.3.0) | 0 | 2,08467 | 2,11263 | <0,001 |
| 48 000 | 50 ms | 0 / −6 | 0,03521 | 0,03533 | <0,001 |
| 44 100 | 50 ms | 0 / −6 | 0,01373 | 0,01347 | <0,001 |

Le script exige moins de 0,05 dB d’écart aux centres et moins de 0,01 dB au retour pour les modes Précis et Réserve. Ces seuils ne s’appliquent pas aux transitions entre bandes, à Vidéo, à Equalizer, à l’ensemble des programmes audio ni à la Mi Box. Le banc ne traverse ni le HAL Xiaomi, ni les autres applications, ni la chaîne HDMI. Les tests Kotlin et Robolectric de GitHub Actions couvrent séparément configuration, gains, modes, navigation, sauvegarde et témoin.
