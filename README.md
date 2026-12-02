<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHCrates

*Caisses à récompenses avec clés, aperçu des lots, ouverture multiple, paliers de rareté, jauge de garantie et lots du mois.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Caisses à récompenses avec clés, aperçu des lots, ouverture multiple, paliers de rareté, jauge de garantie et lots du mois.

Utilisé sur : **Opale**.

## Paliers, jauge et garanties

- **Paliers de rareté** (`paliers` dans `config.yml`) : chaque récompense peut désigner son palier avec `Palier:`. Le palier donne la ligne « Rareté » de l'aperçu, la couleur du cadre quand la roulette ralentit, la couleur des scènes (`couleur`, sinon celle du nom), le son, le feu d'artifice, le lot qui jaillit à l'écran comme un totem, le titre et l'annonce au serveur. Une récompense sans palier garde le son `SoundWin` de la caisse et `FireworkOnWin`.
- **Roulette pondérée** : les lots qui défilent sont tirés selon leurs vraies chances.
- **Jauge de garantie** (`Jauge:` dans une caisse) : après `Seuil - 1` clés sans lot d'un des paliers visés, la clé suivante tire seulement parmi eux. Elle repart à zéro dès qu'un de ces lots sort. L'état s'affiche en barre d'action après chaque ouverture et à la réception de clés.
- **Première clé** (`PremiereOuverture:`) : la toute première clé d'un joueur tire parmi les lots du palier donné ou mieux.
- **Lots du mois** (`Rotation:`) : un seul des lots listés est gagnable chaque mois, à tour de rôle.
- **Conditions** (`Condition:` d'une récompense) : lot gagnable et visible seulement si la comparaison PlaceholderAPI est vraie. Les commandes des récompenses passent aussi par PlaceholderAPI.
- **Ouverture multiple** : `/crate openall` et Shift+clic droit sur le bloc d'une QuickCrate ouvrent toutes les clés (mises de côté puis celles de l'inventaire), avec un récapitulatif du plus courant au plus rare, un seul son et le dévoilement du meilleur lot. Refusée sur une caisse qui a `OuvertureMultiple: false`. S'arrête quand l'inventaire est plein.
- **Ouverture sans clé** : `/shcrates forceopen <joueur> <caisse> [nombre]` ouvre la caisse au joueur avec son animation, sans clé (récompense d'un boss, d'un événement, d'un lot d'enchère...). Plusieurs ouvertures se jouent l'une après l'autre : la suivante commence quand la scène est finie ou que le menu de l'animation est fermé. Si le joueur se déconnecte, les ouvertures en attente lui sont données tout de suite.
- **Relance par caisse** : `Relance: false` retire la relance d'une caisse, même aux joueurs qui ont `shcrates.reroll.*`.
- **Message de gain par caisse** : `MessageGain` remplace le message `crate_opened` pour cette caisse (`%crate_display_name%`, `%reward_display_name%`, `%tier%`, `%player_name%`), par exemple pour une caisse ouverte par un voucher ou un boss, qui n'est pas « une box ».
- **Ouverture sur le bloc** (`Bloc:` d'une caisse) : `Commandes` lancées par la console quand la caisse est ouverte sur son bloc (`%player%`, `%world%`, `%x%`, `%y%`, `%z%`, `%crate%`, PlaceholderAPI), par exemple `bdc animation play %player% ouverture %x% %y% %z% %world%` pour animer un coffre BlockDisplayCreator posé sur le bloc, et `DelaiMenu` ticks d'attente avant l'animation de la caisse pour le voir s'ouvrir. Une QuickCrate peut faire sortir son lot du coffre (`DelaiApparition`, `HauteurDepart`, `DureeMontee`).
- **Plusieurs tirages par ouverture** (`Tirages: 7`) : une ouverture tire autant de lots, montrés tous ensemble par une seule scène (`PINATA`), chacun donné avec le `MessageGain` de la caisse quand il rejoint le joueur. Un lot `Vide: true` est un tirage perdant : ni montré, ni annoncé (ses commandes éventuelles passent). Sans place pour la scène, ou pour un joueur Bedrock, tous les lots sont donnés tout de suite. Une déconnexion pendant la scène donne ceux qui restent.
- **Clés** : une clé est toujours un objet. La clé en main sert d'abord, puis n'importe quelle clé de l'inventaire, au bloc comme avec `/crate open` (menu /box). Une clé donnée quand l'inventaire est plein est **mise de côté** et arrive toute seule dès qu'une place se libère (essai à la connexion puis toutes les `cles-de-cote.intervalle` ticks, messages `key_set_aside` et `key_pending_delivered`) ; une clé rendue après une ouverture impossible suit le même chemin. Les clés virtuelles encore enregistrées sont rangées au même endroit : elles deviennent de vraies clés à la connexion suivante du joueur. Le 5e mot `physical` / `virtual` de `givekey` et `giveall` est accepté, sans effet.
- **Clés d'un ancien format** : une clé donnée avant un changement du nom ou de la description de sa caisse, ou avec une description au lien sans clic (clés d'avant la migration), est remplacée, à la connexion, à l'ouverture d'un coffre, après un ramassage et toutes les 30 s environ, par la clé que le plugin donne aujourd'hui pour la même caisse (même quantité, même case). Les anciennes et les nouvelles clés s'empilent donc. Une clé dont la caisse n'existe plus reste telle quelle.
- **Réception de clés** (`AnnonceReception: true`) : message, son et état de la jauge quand le joueur reçoit des clés de la caisse.
- Une animation en GUI donne le lot dès la fin du défilement quand le joueur ne peut pas le relancer ; avec une relance possible, il est donné à la fermeture, une fois le choix fait.

Les compteurs (jauge, clés ouvertes, première clé, meilleur palier) sont rangés avec les clés mises de côté du joueur : section `progression` de `playerdata/<uuid>.yml`, ou lignes `#<compteur>` de la table `shcrates_keys` en mode réseau.

## Scènes d'ouverture

Trois animations se jouent dans le monde, devant le joueur, au lieu d'un menu (`Animation.Type` d'une caisse) :

- **COFFRE_CELESTE** (Box Légendaire, environ 9 s) : un coffre-fort sinistre (vault ominous) tombe du ciel dans une traînée de feu d'âme, ou apparaît sur place sous un plafond. Il s'éveille, six lots de la box tournent autour de lui comme une machine à sous qui ralentit, puis sont aspirés. Son contour monte de palier en palier (couleur de chaque palier) jusqu'à celui du lot, il s'ouvre et éjecte le lot, qui flotte avec son nom et son palier. Le titre du palier s'affiche quand la scène s'efface.
- **MIROIR** (Box Cosmétique, environ 8 s) : un miroir doré se forme ; dedans, le reflet du joueur (entité Mannequin avec son skin et son pseudo) suit son regard et ses coups de bras. Des cosmétiques défilent au-dessus, le cadre monte de palier en palier, puis le cosmétique gagné entre dans le miroir et le reflet l'essaie (`Essayage` du lot) : titre devant son pseudo, compagnon sur l'épaule, ou particules autour de lui. Le miroir éclate. Proposer d'équiper le cosmétique gagné passe par les commandes du lot (un dialogue SHDialogs `shdialogs open nouveau-compagnon …`, par exemple).
- **PINATA** (Coffre de VoteParty, une caisse à plusieurs `Tirages`, 10 à 15 s) : un lama-piñata en papier crépon descend du ciel sous trois ballons (ou grandit sur place sous un plafond) et se balance. Le joueur le frappe (clic gauche en le visant, la barre d'action le rappelle) : il part en arrière et revient ; au troisième coup, en s'accroupissant, ou seul au bout de 6 s, il éclate en morceaux sous une pluie de confettis et les ballons s'envolent. Les lots en jaillissent l'un après l'autre et retombent en arc devant le joueur, du plus courant au plus rare (le meilleur au milieu, en dernier), avec leur quantité dessous et le nom du lot regardé au-dessus (pour le joueur seul). Puis ils filent vers lui un par un et lui sont donnés. Le modèle est fait dans Blockbench en têtes de joueur (`scenes/pinata.yml` du jar).
- **PAQUET** (Boîte de 3 décorations, une caisse à plusieurs `Tirages`, 8 à 12 s) : un carton de déménagement (scotch violet de /deco, étiquette, « déco » écrit au marqueur) tombe devant le joueur, s'écrase et rebondit (ses rabats, plus légers, se soulèvent sous le choc), puis gigote. Le joueur le frappe (clic gauche en le visant, même pendant la chute : il s'ouvre dès qu'il est posé), ou il s'ouvre seul au bout de 4 s ; s'accroupir passe directement à l'ouverture. Le scotch se décolle et s'envole, les rabats s'ouvrent, le papier de soie gonfle, et les lots sortent un par un, du plus courant au plus rare, le meilleur en dernier au milieu. **Un lot est donné au moment où il sort** et la scène montre ce qu'il a vraiment donné (l'objet arrivé dans l'inventaire, ou posé sur le joueur s'il est plein) : si c'est un bloc de BlockDisplayCreator (une décoration), son vrai modèle 3D sort du carton, ramené à `scenes.modeles-bdc.hauteur` blocs, sinon son objet. Aucun lot n'a donc besoin de nommer la décoration : la table `boite-decoration` tire dans les listes RandomCommand `deco1`..`deco3`. Les modèles lus sont gardés dans `plugins/SHCrates/modeles-bdc/` (relus si leur fichier BDC change). Modèle du paquet : `scenes/boite_decoration.yml` du jar.

Règles communes :

- **Place** : une scène ne se joue que là où elle se voit bien. Rien dans son volume (blocs, entités, hologrammes et PNJ de FancyHolograms, DecentHolograms, FancyNpcs, décors de BlockDisplayCreator, autres scènes, autres joueurs) ni entre les yeux du joueur et elle. Plusieurs places devant le joueur sont essayées, à l'échelle 1 puis plus petite ; une place décalée de plus de 25° tourne la caméra du joueur vers elle. Dans les mondes listés dans `scenes.mondes-emplacements` (aucun par défaut), seuls les emplacements posés avec `/shcrates scene add` sont utilisés. Sans place correcte, ou pour un joueur Bedrock, l'ouverture prend l'animation en menu `Animation.Repli` (ROULETTE par défaut).
- **Lot** : donné quand il sort de la scène. S'accroupir passe directement au lot ; un joueur qui s'éloigne (`scenes.distance-abandon`), change de monde ou se déconnecte reçoit son lot tout de suite. Un joueur qui peut relancer voit à la fin un dialogue « Garder ce lot / Relancer » (lot gardé sans réponse au bout de 30 s).
- **Plusieurs joueurs** : les scènes ne se chevauchent jamais, un joueur qui ouvre ne voit que la sienne, les autres joueurs à moins de `scenes.visible-autour` blocs voient les plus proches (`scenes.max-par-spectateur`) avec le nom de leur joueur au-dessus, et n'entendent que les grands moments, moins fort.
- **Entités** : block, item et text displays (mouvements interpolés par le client) et un Mannequin, envoyés seulement à ceux qui voient la scène. Les displays n'existent que chez ces joueurs : le serveur ne les ajoute jamais au monde (rien à faire vivre ni à suivre, rien ne reste après un arrêt), il envoie à la fin de chaque tick ce que la scène a changé, dans l'ordre de son propre suivi des entités. Seul le reflet du Miroir (Mannequin) est une vraie entité, non sauvegardée, protégée des coups et des clics. Une lumière côté client éclaire le reflet la nuit.
- **Totem du lot** : pour un palier qui a `totem: true`, c'est le lot lui-même qui jaillit à l'écran du joueur comme un totem d'immortalité, dans toutes les animations. Les feux d'artifice des paliers ne blessent personne.

Clés des récompenses pour le Miroir :

```yaml
    Essayage:
      Type: PARTICULE          # COMPAGNON, PARTICULE ou TITRE
      Particules:              # PARTICULE : « HEART », « DUST purple 1.2 », « NOTE random », « DUST_COLOR_TRANSITION #C80000 #460000 »
      - 'WITCH'
      - 'DUST purple'
      Titre: '&7[&aLucky&2☘&7]' # TITRE : texte affiché devant le pseudo du reflet
```

Réglages dans la section `scenes` de `config.yml` (visibilité, accroupi, distance d'abandon, mondes à emplacements, plugins d'hologrammes à éviter, sons de chaque moment) et `aveugler-pendant-dialogues`. Les emplacements sont gardés dans `scenes.yml`.

## Dépendances

- Optionnelles : `PlaceholderAPI`, `Vault`, `SHLogs`, `SHNetwork` (mode réseau), `BlockDisplayCreator` (une décoration gagnée dans une scène sort sous son vrai modèle 3D)

## Mode réseau

Avec **SHNetwork** installé (et `reseau.actif: true`, valeur par défaut), plusieurs serveurs de jeu partagent les clés mises de côté :

- elles sont en MariaDB (table `shcrates_keys` : `uuid`, `crate`, `amount`) au lieu de `playerdata/<uuid>.yml` ;
- à la connexion, une fois que l'autre serveur a fini de sauvegarder le joueur, ses clés sont lues en base et gardées en mémoire ;
- chaque clé ajoutée, ouverte ou retirée change la mémoire tout de suite et la base reçoit l'écart (`+n` ou `-n`), jamais le total ;
- `givekey`, `takekey`, `open` et `openall` visant un joueur d'un autre serveur sont exécutés là où il se trouve ; `giveall` donne aussi les clés aux joueurs des autres serveurs ;
- `keys` et `preview` visant un joueur d'un autre serveur répondent qu'il faut les lancer depuis son serveur ;
- les clés déjà dans `playerdata/` se copient une fois avec `/shcrates import`, sans rien écraser (permission `shcrates.admin.import`).

Les blocs de caisse (`locations.yml`) restent propres à chaque serveur : les caisses physiques ne se trouvent que sur celui qui a leur monde. Les clés physiques sont des objets (données de l'objet) et suivent le joueur avec son inventaire.

Sans SHNetwork, ou sans les clés `reseau` dans la configuration, les clés restent dans les fichiers `playerdata/`. Si la base est injoignable au démarrage, il reste en mode local. La table se crée toute seule, ou à la main avec `sql/schema.sql`.

## Logs

Chaque récompense gagnée est écrite dans SHLogs, avec un fichier par caisse (`LogFile` dans le fichier de la caisse, par défaut le nom du fichier). Le texte de la ligne se règle avec `reward_log_format`. Sans SHLogs, la ligne est écrite dans la console. Chaque don de clés (`givekey`) est noté dans le fichier `cles` ; depuis la console, `givekey` ne répond qu'en cas d'erreur (les votes, le site et les quêtes en lancent en grand nombre). `log_rewards_to_console: true` recopie aussi les gains dans la console.

## Commandes

`/crate` est la commande des joueurs, `/shcrates` (alias `/shcr`) celle de l'administration. Les deux acceptent toutes les sous-commandes, sous réserve des permissions : `/shcrates preview` et `/shcrates open` marchent donc aussi. Sans argument, ou avec une sous-commande inconnue, une ligne d'usage ne liste que les sous-commandes permises à l'expéditeur.

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/crate preview <caisse> [joueur]` | `/shcrates preview` | Ouvre l'aperçu d'une caisse. | `shcrates.use` et `shcrates.preview.<caisse>` |
| `/crate open <caisse> [joueur]` | `/shcrates open` | Ouvre une caisse. | `shcrates.use` et `shcrates.open.<caisse>` |
| `/crate openall <caisse> [joueur]` | `/shcrates openall` | Ouvre toutes les clés d'une caisse. | idem `open` |
| `/crate keys [joueur]` | `/shcrates keys` | Affiche les clés d'un joueur. | `shcrates.keys` ; autre joueur : `shcrates.admin.keysothers` |
| `/crate stats [joueur]` | `/shcrates stats` | Clés ouvertes, meilleur palier, jauge et collection par caisse. | `shcrates.use` ; autre joueur : `shcrates.admin.statsothers` |
| `/crate list` | `/shcrates list` | Liste les caisses. | `shcrates.list` |
| `/shcrates givekey <joueur> <caisse> <nombre>` | `/shcr` | Donne des clés (le surplus est mis de côté si l'inventaire est plein). | `shcrates.admin.givekey` |
| `/shcrates forceopen <joueur> <caisse> [nombre]` | `/shcr` | Ouvre la caisse au joueur sans clé, avec son animation ; plusieurs ouvertures l'une après l'autre. | `shcrates.admin.forceopen` |
| `/shcrates takekey <joueur> <caisse> <nombre> [cote]` | `/shcr` | Retire des clés de l'inventaire, ou mises de côté avec `cote`. | `shcrates.admin.takekey` |
| `/shcrates giveall <caisse> <nombre>` | `/shcr` | Donne des clés à tous les joueurs en ligne. | `shcrates.admin.giveall` |
| `/shcrates setblock <caisse>` | `/shcr` | Définit le bloc visé comme caisse. | `shcrates.admin.setblock` |
| `/shcrates removeblock` | `/shcr` | Retire la caisse du bloc visé. | `shcrates.admin.removeblock` |
| `/shcrates info <caisse>` | `/shcr` | Nom, bloc, clé, animation, récompenses et blocs posés. | `shcrates.admin.info` |
| `/shcrates reload` | `/shcr` | Relit `config.yml`, `messages.yml`, `crates/` et `locations.yml`. Un fichier illisible ou une caisse inutilisable annule tout. | `shcrates.admin.reload` |
| `/shcrates import` | `/shcr` | Mode réseau : copie les clés mises de côté de `playerdata/` dans la base. | `shcrates.admin.import` |
| `/shcrates scene add [échelle]` | `/shcr` | Pose un emplacement de scène à la position du joueur (au sol). | `shcrates.admin.scene` |
| `/shcrates scene remove` | `/shcr` | Retire l'emplacement le plus proche (3 blocs). | `shcrates.admin.scene` |
| `/shcrates scene list` | `/shcr` | Emplacements du monde du joueur. | `shcrates.admin.scene` |
| `/shcrates scene test <caisse> [lot]` | `/shcr` | Joue la scène d'une caisse sans clé et sans rien donner. | `shcrates.admin.scene` |

Les sous-commandes d'administration marchent depuis la console ; `setblock` et `removeblock` ont besoin du bloc visé par un joueur.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shcrates.*` | Tous les droits (parent de `shcrates.admin` et `shcrates.use`). | `op` |
| `shcrates.use` | Utiliser `/crate` et les sous-commandes joueur. | `true` |
| `shcrates.list` | `/crate list`. | `op` |
| `shcrates.keys` | `/crate keys`. | `op` |
| `shcrates.open.<caisse>` / `shcrates.open.*` | Ouvrir une caisse (`shcrates.open.ordinaire`). | `op` |
| `shcrates.preview.<caisse>` / `shcrates.preview.*` | Aperçu d'une caisse. | `op` |
| `shcrates.reroll.<caisse>` / `shcrates.reroll.*` | Relancer une récompense. | `op` |
| `shcrates.removeblock.<caisse>` | Casser le bloc d'une caisse. | `op` |
| `shcrates.bypass.creative` | Ouvrir une caisse en mode créatif (ne se déduit pas de `shcrates.admin`). | `op` |
| `shcrates.admin` | Toute l'administration, aperçu et ouverture de toutes les caisses (parent des nœuds suivants). | `op` |
| `shcrates.admin.reload` | Recharger la configuration, les messages, les caisses et les emplacements. | `op` |
| `shcrates.admin.givekey` | Donner des clés à un joueur. | `op` |
| `shcrates.admin.takekey` | Retirer des clés à un joueur. | `op` |
| `shcrates.admin.giveall` | Donner des clés à tous les joueurs en ligne. | `op` |
| `shcrates.admin.setblock` | Définir le bloc visé comme caisse. | `op` |
| `shcrates.admin.removeblock` | Retirer une caisse du bloc visé, ou casser un bloc de caisse. | `op` |
| `shcrates.admin.import` | Mode réseau : copier les clés mises de côté de `playerdata/` dans la base. | `op` |
| `shcrates.admin.info` | Consulter une caisse chargée. | `op` |
| `shcrates.admin.forceopen` | Ouvrir une caisse à un joueur sans clé (`/shcrates forceopen`). | `op` |
| `shcrates.admin.scene` | Emplacements des scènes d'ouverture et essai d'une scène. | `op` |
| `shcrates.admin.previewothers` | Ouvrir l'aperçu d'une caisse pour un autre joueur. | `op` |
| `shcrates.admin.openothers` | Ouvrir une caisse pour un autre joueur. | `op` |
| `shcrates.admin.keysothers` | Voir les clés d'un autre joueur. | `op` |
| `shcrates.admin.statsothers` | Voir les statistiques de box d'un autre joueur. | `op` |

## Placeholders

| Placeholder | Valeur |
|---|---|
| `%shcrates_virtual_<caisse>%` / `%shcrates_physical_<caisse>%` | Clés mises de côté / dans l'inventaire du joueur. |
| `%shcrates_virtual_total%` / `%shcrates_physical_total%` | Total de clés mises de côté / dans l'inventaire. |
| `%shcrates_jauge_<caisse>%` / `%shcrates_jauge_seuil_<caisse>%` / `%shcrates_jauge_reste_<caisse>%` | Jauge du joueur, seuil, clés restantes avant la garantie. |
| `%shcrates_jauge_barre_<caisse>%` | Barre de 20 segments. |
| `%shcrates_ouvertures_<caisse>%` | Clés ouvertes par le joueur. |
| `%shcrates_premiere_<caisse>%` | Texte de la garantie de première clé tant qu'elle n'est pas utilisée, vide ensuite. |
| `%shcrates_rotation_<caisse>%` | Nom du lot en rotation ce mois-ci. |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHCrates/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/messages.yml">messages.yml</a>
└── crates/
    └── <a href="src/main/resources/crates/ordinaire.yml">ordinaire.yml</a>
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
