# OctoEQ TV 0.4.1 — surround facultatif en mode Précis

Application Android TV (Android 7/API 24 minimum). **Sur Mi Box, commencer par Précis, portée globale, sortie PCM stéréo.** Le moteur effectivement chargé est affiché sous le titre. L’APK ne peut pas imposer le traitement à toutes les applications.

## Régler le surround en mode Précis

1. Activer l’EQ, choisir **Précis** puis **Surround** en haut de l’écran. Depuis les préréglages, ↓ mène aussi au bouton **+**.
2. Régler avec **− / +** par pas de 10 %. **Couper** remet le surround à 0 % sans toucher aux bandes. Sur un pilote à intensité fixe, **+** active et **−** désactive. Le réglage de Précis est indépendant de Compatibilité, à 0 % par défaut.
3. **Sortie : Auto** suit le choix d’Android. Si le pilote indique « Inactif sur cette sortie » en HDMI, appuyer sur **Sortie : Auto** pour passer à **Essai TV**. OctoEQ demande d’abord un traitement pour enceintes, puis un traitement binaural prévu pour casque si le premier est refusé. Le résultat dépend du pilote. Appuyer à nouveau pour revenir à Auto.

La carte affiche la consigne et, si possible, le mode et l’intensité renvoyés par Android. Sans session active, la consigne est simplement mémorisée. La spatialisation peut modifier le niveau sonore, même si l’entrée EQ est fixe. **Test volume** la suspend puis restaure le réglage. Le BassBoost matériel reste réservé au mode Compatibilité.

## Quel mode choisir ?

| Moteur | Fonctionnement |
| --- | --- |
| **Précis** (défaut) | DynamicsProcessing, dix bandes, entrée fixe à 0 dB. Séparation améliorée des graves, surround en option. |
| **Vidéo** | Même courbe et même niveau, fenêtre plus courte pour réduire le décalage avec l’image, au prix d’une moindre précision dans les graves. |
| **Réserve** | Même précision, entrée fixe à −6 dB dès l’activation. À essayer si seules les crêtes fortes déclenchent une baisse. Son de départ volontairement plus faible. |
| **Android stable** | Equalizer matériel ou logiciel selon l’appareil. Chaque bande démarre avec une atténuation fixe (jusqu’à 3 dB). Les réglages sont relatifs à cette base : +3 dB remonte une bande de −3 à 0 dB. Aucun gain natif positif. |
| **Compatibilité** | Ancien Equalizer, BassBoost et Virtualizer si disponibles. Le volume peut varier avec les réglages du pilote. |

Les trois premiers modes demandent Android 9+ et un moteur DynamicsProcessing compatible. Si la fenêtre est refusée, OctoEQ réessaie avec une fenêtre courte puis utilise **Android stable** en dernier recours. Le mode demandé et le pilote réel peuvent donc différer. Diagnostic / aide indique le pilote, son fournisseur, l’entrée lue et le nombre de corrections quand disponibles.

Les réglages Précis, Vidéo et Réserve reprennent la courbe fidèle de la 0.3.0. Une ancienne sélection explicite de Compatibilité est conservée : choisir Précis pour essayer la correction. Android stable possède sa propre courbe, initialement plate relativement à sa marge. Les autres réglages restent enregistrés. L’interface ne change jamais le volume système.

## Pourquoi une seule bande pouvait faire baisser le reste

- **Repli vers Equalizer** : dans la 0.3.0, le refus de DynamicsProcessing rétablissait les gains positifs de l’ancien Equalizer. Une implémentation Android LVM calcule une réduction **générale** à partir de ces gains, des basses et du surround. En Android stable, le décalage de chaque bande est constant, même à plat ; il ne suit ni le maximum ni la moyenne. Les bandes matérielles se chevauchent et la courbe de départ peut ne pas être parfaitement plate acoustiquement. Ce mode évite ce calcul pour l’EQ LVM de référence, sans garantir le fonctionnement de chaque pilote.
- **Résolution des graves** : sur le moteur Android de référence, la fenêtre de 10 ms mélangeait notamment 62 et 125 Hz. En Précis la demande est de 50 ms. Pour ±3 dB bande par bande à 48 kHz, l’écart maximal mesuré sur les neuf autres fréquences centrales passe de 2,085 à 0,035 dB. [Méthode, code et limites](ARCHITECTURE_MODES.md). Ce test ne reproduit pas une baisse uniforme et ne mesure pas la Mi Box.
- **Gain global** : après une modification, OctoEQ contrôle l’entrée déclarée par DynamicsProcessing, immédiatement puis après stabilisation. Si elle dérive, il rétablit uniquement sa consigne fixe. Pas de compresseur, limiteur, normalisation ou BassBoost dans ces modes. Le surround de Précis est indépendant et désactivé par défaut. Un lecteur, un téléviseur ou un ampli peuvent encore traiter les crêtes en aval. Diminuer une bande bien présente dans le morceau diminue aussi son énergie totale même si les autres restent identiques.

## Test volume sur la box

1. Mettre les lecteurs en pause. Activer l’EQ, choisir **Précis** et **Portée : globale (essai)**. Vérifier le moteur réel dans **Diagnostic / aide**.
2. Lancer **Test volume → Écouter**. Le son à 1 kHz doit rester stable pendant les cinq premières étapes (plat, graves +3, plat, graves −3, plat), puis baisser à la sixième. Les gains sont limités aux possibilités du matériel. Le test ne modifie pas les réglages sauvegardés. Arrêt automatique après 18 secondes, ou par Retour.
3. Si la dernière étape ne change rien, le signal peut contourner le moteur global. Si le témoin baisse dès le réglage des graves, comparer **Android stable**. Si le témoin reste stable mais que la musique baisse sur les crêtes, comparer **Réserve** à volume d’écoute comparable, et désactiver les traitements automatiques de la TV ou de l’ampli. Pour une lecture vidéo en retard, essayer **Vidéo**.
4. Refaire la comparaison dans le lecteur concerné avec ses effets désactivés, un profil Plat et une seule bande modifiée de 1 à 3 dB. Le son témoin utilise la sortie de l’application et ne prouve pas le traitement d’un lecteur tiers.

## Toutes les applications de la box ?

**Pas de garantie avec un APK ordinaire sans privilèges système.**

- **Portée globale (essai)** : attachement à la session 0. Android déprécie cet usage pour les effets d'insertion ; le firmware peut refuser l'effet ou certains chemins peuvent le contourner.
- **Lecteurs compatibles** : le service déjà actif écoute les annonces `OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `CLOSE_AUDIO_EFFECT_CONTROL_SESSION`. Relancer la lecture après avoir choisi cette portée. Seuls les lecteurs qui annoncent leur session sont traitables. Aucun scan caché ni accès arbitraire à toutes les sessions. La liste en mémoire est bornée à 16 sessions, les annonces dupliquées sont ignorées, les effets sont libérés à la fermeture de la session.
- Certains lecteurs n'annoncent rien. Le passthrough/bitstream HDMI et certains chemins offload peuvent contourner le traitement. Essayer une sortie PCM/stéréo. Les essais sur le moteur de référence sont en stéréo.
- Octo Stream peut filtrer directement ses propres échantillons PCM avant la sortie. Un égaliseur externe n’accède pas au flux décodé de tous les autres lecteurs. Aucune capture/relecture ni modification système.

Le compteur de sessions et le contrôle acquis sont des diagnostics de connexion, pas des preuves acoustiques.

## Télécommande et sauvegarde

OK entre/sort du réglage. En réglage : haut/bas ajuste la bande de 1 dB. En navigation : haut revient à EQ, bas aux profils, gauche/droite change de bande. Retour quitte d'abord le réglage puis ferme l'écran. Les préférences sont automatiquement conservées ; les effets appartiennent à un service de premier plan, avec notification et arrêt explicite. Pas de démarrage au boot. Après un arrêt forcé, rouvrir OctoEQ. Le fabricant peut interrompre le service.

Les boutons de portée, de moteur et Diagnostic/aide décrivent le fonctionnement réel. Le graphique est décoratif. Le surround Virtualizer n'est pas du 5.1 et est déprécié depuis API 35.

## Compilation et APK

JDK 17, SDK 35, Gradle 8.11.1 : `gradle testDebugUnitTest lintDebug assembleDebug` (pas de wrapper livré). GitHub Actions exécute tests, lint, compilation, vérification de signature et manifeste TV/service ; un push main réussi publie une préversion, APK et SHA256SUMS.

APK de test signé debug : la clé CI peut changer ; une désinstallation de l'ancien APK peut être nécessaire, avec perte des réglages. Une signature de distribution durable n'est pas encore configurée. Déclaration `specialUse` à faire examiner pour une éventuelle publication Play Store.

## Sources primaires

- [Android Virtualizer : intensité, sortie réelle et sélection du mode](https://developer.android.com/reference/android/media/audiofx/Virtualizer)
- [Equalizer : session 0 dépréciée](https://developer.android.com/reference/android/media/audiofx/Equalizer)
- [Annonces des sessions audio](https://developer.android.com/reference/android/media/audiofx/AudioEffect#ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
- [AOSP LVM : réduction globale liée à l’énergie des gains positifs](https://android.googlesource.com/platform/frameworks/av/+/b0bcddb/media/libeffects/lvm/wrapper/Bundle/EffectBundle.cpp#722)
- [AOSP LVM : EqualizerLimitBandLevels et gainCorrection](https://android.googlesource.com/platform/frameworks/av/+/12834fe289e8173e94f31603fa6d313abe56ad70/media/libeffects/lvm/wrapper/Bundle/EffectBundle.cpp)
- [Configuration DynamicsProcessing](https://developer.android.com/reference/android/media/audiofx/DynamicsProcessing.Config.Builder)
- [Bandes et fréquences de coupure](https://developer.android.com/reference/android/media/audiofx/DynamicsProcessing.EqBand)
- [Services de premier plan](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)
