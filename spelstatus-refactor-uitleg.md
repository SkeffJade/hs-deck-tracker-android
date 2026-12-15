# Refactorplan `SpelStatus.kt`

**Voor:** de originele auteur van de deck-tracker  
**Doel:** uitleg van de voorgestelde refactor, geschreven zodat een student kan meelezen en begrijpt *waarom* elke stap helpt  
**Status:** uitgevoerd — sectie 10 beschrijft wat er in de code zit, waar van het plan is afgeweken en hoe je het controleert. De tests zijn nog **niet** gedraaid (zie 10.8).

---

## 0. Kort antwoord

`SpelStatus.kt` kan sneller en surtout makkelijker te doorgronden worden, maar niet door blind alles te cachen of te paralleliseren. De voorgestelde volgorde is:

1. **Eerst gedrag vastleggen en meten.** Bestaande tests uitbreiden, een opgenomen `Power.log` als replay-fixture gebruiken en een kleine benchmark maken.
2. **String-tags vervangen door getypeerde velden/enums.** Waarden zoals `ZONE`, `CARDTYPE`, `HEALTH` en `DAMAGE` worden één keer bij het inlezen geparseerd, niet bij elke query opnieuw opgezocht en geconverteerd.
3. **`entiteiten` afschermen en indexeren.** De publieke `HashMap` wordt privé. Alle wijzigingen lopen via één klein aantal methodes, die ook indexen per speler/zone bijhouden. Daardoor hoeven de afgeleide functies niet steeds alle entiteiten af te lopen.
4. **De logparser goedkoper maken.** Nu worden op bijna elke regel meerdere regexes na elkaar geprobeerd. Eerst op prefix dispatchen en pas dan de juiste regex/parser gebruiken is een grote en veilige winst.
5. **Alleen cachen waar het echt iets oplevert.** `versie` alleen ophogen bij een zichtbare wijziging, en eventueel afgeleide weergavedata cachen per `(versie, speler)`. Daarbij hoort ook de lock in `OverlayService` korter maken: data ophalen onder de lock, views daarbuiten opbouwen.

**Niet doen: de lussen over entiteiten parallel maken.** De uitleg staat in sectie 7. Kort: het aantal entiteiten is klein, de overhead van taken/threads is dan groter dan de winst, de gedeelde mutable state is niet thread-safe, en de volgorde van gebeurtenissen en weergave is op meer plaatsen belangrijk dan op het eerste gezicht lijkt.

---

## 1. Waar de tijd nu naartoe gaat

Er zijn twee soorten "hot paths":

| Pad | Wat er nu gebeurt | Waarom dat onnodig werk is |
|---|---|---|
| Elke regel uit `Power.log` | `verwerk()` probeert eerst `SPELERNAAM`, dan `PREFIX`, en daarna achter elkaar `R_GAME`, `R_SPELER`, `R_FULL`, `R_SHOW`, `R_CHANGE`, `R_HIDE`, `R_TAG_CHANGE`, `R_BLOCK`. Elke `.find()` zoekt door de hele regel en controleert daarna of de match op positie 0 begon. | Voor een gewone `TAG_CHANGE`-regel worden zo'n 7–8 regexzoekopdrachten uitgevoerd waarvan er maar één matcht. Een simpele prefix-check kan de juiste handler direct kiezen. |
| Elke `zetTag()` en elke query | `Entiteit` slaat alles op in `HashMap<String, String>`. Elke `int("...")`, `zone` en `type` doet een string-key lookup en `toIntOrNull()`. | Dit gebeurt steeds opnieuw voor dezelfde onveranderlijke tagwaarde. De waarde verandert alleen als er een nieuwe tagregel is. |
| Weergave (max. ~3×/s, maar elke wijziging van `versie`) | `effecten()`, `statistieken()`, `hand()`, `eigenResterend()` en `deckGrootte()` lopen elk `entiteiten.values` af en vergelijken strings. Daarna worden namen en strings opnieuw opgebouwd. | Meerdere queries per refresh doen hetzelfde scanwerk. Bovendien doet `toon()` dit terwijl de lock vastgehouden wordt, waardoor de log-lezer kan wachten. |
| Elke power-regel | `versie++` gebeurt al direct na de `PREFIX`-match, ook als de regel niets verandert. | De UI denkt dan dat er iets nieuws is en plant een refresh voor werk dat vaak geen zichtbaar effect heeft. |

**Belangrijke nuance:** een potje Hearthstone heeft waarschijnlijk maar enkele tientallen tot ongeveer honderd entiteiten. Een lineaire scan over 100 objecten is op zichzelf niet dramatisch. De grootste winst zit daarom in:

- het vermijden van **herhaald parsewerk** (regexes, `toIntOrNull`, stringvergelijkingen);
- het vermijden dat dezelfde afgeleide data **meerdere keren per refresh** opnieuw wordt berekend;
- het vermijden van onnodige UI-refreshes;
- onderhoudbaarheid: getypeerde data en één mutatiepad maken optimalisaties en caches überhaupt betrouwbaar.

Dit is ook de les voor de student: **eerst meten en de hot path begrijpen, dan pas optimaliseren.** Een cache toevoegen aan iets wat 2 microseconden kost, maakt het vaak langzamer en foutgevoeliger.

---

## 2. Stap 0 — gedrag vastleggen en meten

Voordat er iets verandert:

- Bestaande tests in `app/src/test/.../SpelStatusTest.kt` blijven leidend.
- Nieuwe **karakteriseringstests** toevoegen voor randgevallen die nu impliciet werken:
  - een entiteit zonder `ZONE`-tag, en een entiteit met een onbekende zonewaarde;
  - `CONTROLLER` die later verandert (de entiteit moet in de juiste index belanden);
  - `SHOW_ENTITY`/`FULL_ENTITY` die `cardId` later invullen;
  - ongeldige getallen in tags (moeten dezelfde default krijgen als nu);
  - `CREATE_GAME`/`reset()` halverwege een test;
  - meerdere geheimen/wapens/betoveringen en de volgorde waarin ze getoond worden.
- Een geanonimiseerde echte `Power.log` bewaren en als replay-test gebruiken. Echte logs bevatten combinaties die je zelf niet snel verzint.
- Een eenvoudige benchmark maken (bijv. een test of los meetcommando) die:
  - N synthetische entiteiten aanmaakt;
  - een stuk of duizend logregels verwerkt;
  - alle afgeleide functies een aantal keer aanroept;
  - de tijd meet vóór en na elke stap.

Zet **geen harde tijdsgrenzen** in gewone unit tests; die zijn flaky op verschillende machines. Gebruik de meting als ontwikkelinstrument en noteer de resultaten in de PR-beschrijving.

Leg ook expliciet vast welke volgorde de UI mag verwachten. Nu leunt bijvoorbeeld de volgorde van `effecten().geheimen` op de toevallige iteratievolgorde van een `HashMap`. Kies liever een bewuste volgorde (bijv. op entiteit-id of `ZONE_POSITION`) en test die.

---

## 3. Stap 1 — van stringly-typed tags naar enums en getypeerde velden

### Huidige situatie

```kotlin
class Entiteit(val id: Int) {
    var cardId = ""
    val tags = HashMap<String, String>()
    ...
    fun tag(n: String) = tags[n] ?: ""
    fun int(n: String) = tags[n]?.toIntOrNull() ?: 0
    val zone get() = tag("ZONE")
    val eigenaar get() = int("CONTROLLER")
    val type get() = tag("CARDTYPE")
}
```

`Herkomst` is al een enum — dat is een goed voorbeeld om te volgen. Maar zone, kaarttype en alle tags zijn nog strings. Daardoor:

- staat een typefout zoals `"ENCANTMENT"` pas bij runtime aan het licht;
- wordt `eigenaar` bij elke aanroep opnieuw uit een string geparseerd;
- worden er in lussen steeds stringvergelijkingen en hash-lookups gedaan;
- weet je als lezer niet welke tags werkelijk gebruikt worden zonder de hele klasse te doorzoeken.

### Voorgesteld model

```kotlin
enum class Zone { DECK, HAND, PLAY, SECRET, GRAVEYARD, OVERIG }
enum class KaartType { MINION, SPELL, WEAPON, HERO, HERO_POWER, ENCHANTMENT, ONBEKEND }

enum class Tag {
    ZONE, CONTROLLER, CARDTYPE, TURN, PLAYSTATE, STATE,
    HERO_ENTITY, RESOURCES, RESOURCES_USED, FATIGUE, CORPSES,
    HEALTH, DAMAGE, ARMOR, ATK, DURABILITY, ATTACHED,
    QUEST_PROGRESS, QUEST_PROGRESS_TOTAL, ZONE_POSITION;
    // eventueel een companion-object met naam -> Tag
}

private class Entiteit(val id: Int) {
    var cardId = ""
    var zone: Zone? = null       // null = nog geen (geldige, niet-lege) ZONE gezien
    var eigenaar = 0
    var type = KaartType.ONBEKEND
    var gezondheid = 0
    var schade = 0
    var armor = 0
    var resources = 0
    var resourcesUsed = 0
    var fatigue = 0
    var corpses = 0
    var atk = 0
    var durability = 0
    var attached = 0
    var questProgress = 0
    var questProgressTotal = 0
    var zonePosition = 0
    var beurtInHand = -1
    var herkomst = Herkomst.ONBEKEND
    var gemaaktDoor: Int? = null
}
```

De exacte indeling (losse velden versus een `EnumMap<Tag, Int>`/`IntArray`) is een ontwerpkeuze:

- **Losse velden** zijn het snelst en het duidelijkst voor de handvol tags die de app echt gebruikt.
- Een `EnumMap` of `IntArray` met een `Tag`-index is compacter als er veel tags bijkomen, maar iets minder zelfdocumenterend.
- Een `Map<String, String>` alleen voor debuggen kan, maar dan moet hij niet in de hot path gebruikt worden.

### Belangrijke details om gedrag te bewaren

- **Stringwaarden parsen aan de grens.** De logregel is tekst; zodra hij `SpelStatus` binnenkomt, zet je `ZONE` om naar `Zone`, `CARDTYPE` naar `KaartType`, getallen naar `Int`. Daarna rekent de rest van de code met enums en ints.
- **Onbekende waarden mogen niet crashen.** Onbekende kaarttypes worden `KaartType.ONBEKEND`, onbekende zones `Zone.OVERIG`. Onbekende tags kunnen genegeerd worden: de huidige code leest ze nergens anders uit dan via `tag()`/`int()`, en de gebruikte tags staan in de enum hierboven. Controleer dat met een test.
- **Onderscheid "nog geen zone" en "een andere zone".** In `zoneWissel()` bestaat nu de conditie:
  ```kotlin
  if (nieuw == "DECK" && oud != "HAND" && oud.isNotEmpty() && e.herkomst != Herkomst.DECK) ...
  ```
  `oud` is `""` als er nog nooit een `ZONE`-tag was, maar bijvoorbeeld `"SETASIDE"` (niet leeg) voor een andere zone. Daarom is `zone: Zone?` hierboven nullable: `null` betekent "nog niet gezet", `Zone.OVERIG` betekent "gezet, maar we kennen de waarde niet". Als je dit verschil laat vallen, verandert de telling `in_deck_geschud` subtiel.
- **Parsefouten:** nu geeft `int()` de waarde `0` bij een ongeldige string, behalve bij `TURN` waar een ongeldige waarde gewoon genegeerd wordt (`toIntOrNull()?.let { ... }`). Bewaar die verschillen expliciet.
- **`when` op enum** compileert naar een goedkope sprong op ordinal, in plaats van stringvergelijkingen en is bovendien exhaustief te controleren door de compiler.

---

## 4. Stap 2 — `entiteiten` afschermen en indexeren

Dit is het antwoord op de opmerking dat het lastig is om te achterhalen wat er met `entiteiten` gebeurt als je alleen GitHub leest. Dat klopt: nu is `entiteiten` een publieke `HashMap` en wordt hij op meerdere plekken direct aangepast:

- `ent(id)` voegt een entiteit toe;
- `zetTag()` past een tag aan;
- `verwerk()` past `cardId`, `herkomst` en `gemaaktDoor` direct op een `Entiteit` aan;
- `reset()` maakt de map leeg;
- `spelers` en `namen` hangen er nauw mee samen.

Als je hier caching of indexen aan toevoegt zonder die mutatiepunten te centraliseren, vergeet je gegarandeerd een keer iets en krijg je verouderde data. Daarom eerst:

### 4.1 Eén eigenaar van de toestand

- Maak `entiteiten` **privé**. Externe code (en de UI) gebruikt alleen query-methodes zoals `hand(p)`, `effecten(p)`, `statistieken(p)`.
- Maak `Entiteit` intern/privé of geef hem alleen setters die via `SpelStatus` lopen. Anders kan een andere klasse nog steeds de invariant "index klopt met entiteit" breken.
- Centraliseer wijzigingen in een paar methodes, bijvoorbeeld:
  - `voegToe(id)` / `entiteit(id)`;
  - `wijzigTag(e, tag, waarde)`;
  - `zetCardId(e, id)`;
  - `markeerAlsGemaakt(e, door)`;
  - `reset()`.

Elke methode die iets wijzigt dat de UI kan zien, roept op zijn beurt één interne `wijzigd()`-functie aan (zie sectie 6).

### 4.2 Indexen per speler en zone

De meeste queries willen geen "alle entiteiten", maar een deelverzameling:

- `hand(p)`: eigenaar `p`, zone `HAND`;
- `effecten(p)`: geheimen (eigenaar `p`, zone `SECRET`), wapens (eigenaar `p`, zone `PLAY`), betoveringen (eigenaar `p` of held, zone `PLAY`);
- `deckGrootte(p)`: eigenaar `p`, zone `DECK`, type niet `ENCHANTMENT`;
- `eigenResterend()`: alleen entiteiten van mij;
- `statistieken(p)`: gebruikt al tellers, maar roept ook `hand` en `deckGrootte` aan.

Houd daarom een index bij:

```kotlin
// Bijvoorbeeld: per eigenaar (0..2) en zone een verzameling entiteiten/ids.
private val perZone: Array<Array<MutableSet<Entiteit>?>>
```

of, eenvoudiger uit te leggen:

```kotlin
private val perSpelerZone = HashMap<Pair<Int, Zone>, MutableSet<Entiteit>>()
```

(De `Array`-variant voorkomt tijdelijke `Pair`-objecten en is sneller, maar de `HashMap`-variant is voor een student makkelijker te lezen. Kies bewust.)

Regels voor de index:

- Een entiteit zonder geldige `CONTROLLER` (0) zit nog in geen enkele spelersindex.
- Als `ZONE` verandert: verwijder de entiteit uit de oude bucket (als die bestond) en voeg hem toe aan de nieuwe bucket. Doe dit vóór of na het aanpassen van de velden, maar consistent; `zoneWissel()` heeft zowel de oude als de nieuwe zone nodig.
- Als `CONTROLLER` verandert: de entiteit verhuist van eigenaar. Dit is een aparte reden om opnieuw te indexeren; de huidige code controleert alleen `ZONE`-wijzigingen, maar queries filteren op `eigenaar`, dus een verkeerde index zou hier direct fout gaan.
- Bij `reset()`: alle buckets leegmaken.
- Een entiteit kan eerst worden aangemaakt (`FULL_ENTITY`) en later via `SHOW_ENTITY` een `cardId` krijgen; de index gaat over eigenaar/zone, niet over `cardId`, dus dat is geen probleem zolang `cardId`-wijzigingen wel de versie bijwerken.
- Wees voorzichtig met `zoneWissel()` en de `inBlok`-tak in `zetTag()`: de huidige code doet daar soms geen `zoneWissel()` (omdat tijdens de opzet eerst alleen de beginzone wordt gezet). De index moet wel altijd kloppen, ook al wordt de transitielogica niet uitgevoerd.

Daarna kunnen queries als volgt:

- `hand(p)` alleen de `HAND`-bucket van `p` sorteren op `ZONE_POSITION` (met id als tie-breaker voor determinisme);
- `deckGrootte(p)` de `DECK`-bucket van `p` tellen zonder `ENCHANTMENT`;
- `effecten(p)` alleen de `SECRET`- en `PLAY`-buckets van `p` bekijken, in plaats van alle entiteiten;
- `statistieken(p)` de al bestaande tellers gebruiken plus de buckets.

**Niet alles indexeren.** `eigenResterend()` over de eigen entiteiten is waarschijnlijk snel genoeg; onderhoud geen tweede teller per kaartnaam tenzij de meting zegt dat het nodig is. Elke extra index is extra code die synchroon moet blijven.

---

## 5. Stap 3 — de logparser: niet elke regel door de regexmolen

Dit is waarschijnlijk de grootste eenvoudige winst in de hot path.

Nu doet `verwerk()` per regel:

1. `SPELERNAAM.find(regel)` (regex over de hele regel);
2. `PREFIX.find(regel)`;
3. daarna een reeks van `R_GAME.find`, `R_SPELER.find`, `R_FULL.find`, ... en pas na een match `takeIf { it.range.first == 0 }`.

Twee problemen:

- `.find()` zoekt door de hele string, terwijl patronen eigenlijk aan het begin moeten matchen. `.find()` + achteraf `range.first == 0` controleert is extra werk.
- De volgorde probeert vaak zes handlers voordat `TAG_CHANGE` gevonden wordt.

Beter:

- Controleer eerst goedkoop of de regel een `DebugPrintGame()`- of `DebugPrintPower()`-regel is (bijv. met `contains`/`indexOf` of een simpele prefixcheck op het vaste deel).
- Haal het relevante deel eraf en kies daarna met een `when` op prefix de handler:

```kotlin
when {
    rest.startsWith("tag=") -> ...
    rest.startsWith("GameEntity") -> ...
    rest.startsWith("Player ") -> ...
    rest.startsWith("FULL_ENTITY") -> ...
    rest.startsWith("SHOW_ENTITY") -> ...
    rest.startsWith("CHANGE_ENTITY") -> ...
    rest.startsWith("HIDE_ENTITY") -> ...
    rest.startsWith("TAG_CHANGE") -> ...
    rest.startsWith("BLOCK_START") -> ...
    rest.startsWith("BLOCK_END") -> ...
}
```

- Gebruik in de gekozen handler `Regex.matchAt(rest, 0)` (of een regex met `^` en een gepaste matchmethode) in plaats van `find` over de hele regel. De regexes zelf staan al mooi in een companion object en worden dus maar één keer gecompileerd — dat is al goed.
- Voor `tag=... value=...` kan na de prefixcheck een eenvoudige regex of substring-parser gebruikt worden. Houd het wel leesbaar; dit is code die door verschillende Hearthstone-versies kan veranderen en dus goed getest moet blijven.
- `verwijzing()` heeft een snelle route voor `[...]` met `id=`, en een langzame route voor namen. De `namen`-map bevat maximaal twee spelers, dus de lineaire lus daarin is verwaarloosbaar; daar hoeft geen ingewikkelde reverse-index bij. Wel kun je de `R_ID`-regex alleen aanroepen als de tekst met `[` begint (dat gebeurt nu al) en misschien vermijden dezelfde regel meerdere keren te parsen.

Let op: testen op echte logregels is hier cruciaal. Een prefixdispatch mag geen geldige regelVariatie (extra spaties, onbekende regelsoorten) laten vallen.

---

## 6. Stap 4 — versie, caches en een snapshot voor de UI

### 6.1 `versie` alleen bij echte wijzigingen

Nu staat `versie++` in `verwerk()` direct na het parsen van de prefix. Elke power-regel verhoogt dus de versie, ook als er niets relevants veranderd is. De overlay gebruikt `versie` om te bepalen of hij opnieuw moet tekenen.

Zet het ophogen in één interne functie, bijvoorbeeld `wijzigd()`, en roep die alleen aan als er echt iets verandert dat de weergave kan beïnvloeden. Denk aan:

- tagwaarde daadwerkelijk anders;
- `turn`, `resultaat`, `ik` (na stemronde) of spelersnamen;
- `gebeurtenissen` (de logregel wordt getoond);
- `deckLijst`/`deckNaam` via `zetDeck`;
- `reset()`/`CREATE_GAME`.

Dit is ook de basis voor eventuele caches: een cache-entry is alleen geldig zolang `versie` gelijk is.

### 6.2 Cachen van afgeleide weergave

Kandidaten zijn de pure functies die nu scannen en strings opbouwen:

- `eigenResterend()`
- `effecten(p)`
- `statistieken(p)`
- eventueel `hand(p)` en `gespeeldeKaarten(p)`

Bijvoorbeeld:

```kotlin
private var effectenCache: Pair<Pair<Long, Int?>, Effecten>? = null

fun effecten(p: Int?): Effecten {
    val sleutel = versie to p
    effectenCache?.takeIf { it.first == sleutel }?.let { return it.second }
    val resultaat = berekenEffecten(p)
    effectenCache = sleutel to resultaat
    return resultaat
}
```

Belangrijke regels:

- Cache alleen **pure** resultaten (of geef onveranderlijke kopieën terug als de aanroeper ze zou kunnen aanpassen).
- Neem alle relevante invoer in de sleutel op: `versie` én `p` (en eventueel `tab`).
- Alle caches worden alleen gebruikt binnen de bestaande lock van `OverlayService`, of ze worden zelf thread-safe gemaakt. Doe niet alsof `SpelStatus` thread-safe is als dat niet zo is; documenteer het contract.
- Cache niet iets wat na de indexering al triviaal goedkoop is. Met een `HAND`-bucket is `hand(p).size` een hash-lookup en een `size`; daar een cache omheen zetten voegt vooral bugs toe.
- `naam(cardId)` doet een `KaartBron.opId`-lookup. Dat is al een map-lookup en waarschijnlijk niet de bottleneck. Een simpele naamcache kan, maar meet eerst; de grootste kosten zitten in herhaald parsewerk en het opnieuw opbouwen van strings/views.

### 6.3 Lock loskoppelen van UI-werk

In `OverlayService.toon()` wordt nu de `synchronized(lock)` vastgehouden terwijl `lijst.removeAllViews()` en alle `TextView`s worden aangemaakt. De log-lezer moet dan wachten tot de UI klaar is.

Beter:

1. Onder de lock: vraag een onveranderlijke **snapshot** of de benodigde afgeleide data op.
2. Buiten de lock: de views opbouwen.

Dat maakt de lock-kritieke sectie kort, voorkomt dat UI-werk en logverwerking elkaar blokkeren, en is meteen de randvoorwaarde als je ooit iets op de achtergrond wilt berekenen. Dit is een kleine, losstaande wijziging in `OverlayService`, maar hij past goed bij deze refactor.

---

## 7. Stap 5 — wel of niet parallel?

De opmerking was: als volgorde niet belangrijk is, kan het misschien parallel; bij volgorde is de overhead misschien niet de moeite waard.

Dat is een goede intuïtie, en het antwoord is hier: **niet paralleliseren**.

Waarom niet:

1. **De logverwerking is een sequentiële state machine.** Regels bouwen op elkaar voort: `CREATE_GAME` reset de staat, `BLOCK_START`/`BLOCK_END` beïnvloeden `inBlok`, een `ZONE`-wissel telt `getrokken`, en `TURN` verandert de beurt voor volgende regels. Als je regels parallel verwerkt, is de volgorde niet meer gedefinieerd en krijg je verkeerde tellingen. Dit is geen "onafhankelijke lijst" maar een gebeurtenissenstroom.
2. **De queries zijn wel onafhankelijk, maar klein.** Tientallen entiteiten scannen kost microseconden. Een taak naar een threadpool sturen, resultaten samenvoegen en synchroniseren kost al snel meer dan dat. Bovendien gebruikt een `parallelStream()` op Android de gemeenschappelijke ForkJoinPool, wat niet ideaal is voor korte taken en conflicteert met een lock die je vasthoudt.
3. **De gedeelde state is niet thread-safe.** `entiteiten`, `tellers`, `gespeeld` en straks de indexen/caches worden aangepast door de logthread en gelezen door de UI-thread onder een lock. Als je binnen die lock werk naar andere threads stuurt dat ook nog eens dezelfde objecten leest, krijg je race-conditions of moet je alles kopiëren. De lock vasthouden terwijl je wacht op worker-threads is een klassieke manier om geen snelheid te winnen (en kan zelfs vastlopen als workers dezelfde lock nodig hebben).
4. **Volgorde is op meer plekken belangrijk dan alleen bij sorteren.** `gespeeld` is een lijst in speelvolgorde, `hand` sorteert op `ZONE_POSITION`, `gebeurtenissen` is chronologisch, en `effecten` heeft nu impliciet een volgorde. Parallelle streams met `forEach` geven geen garantie; met `collect` betaal je extra overhead.

**Als je later toch twijfelt:** maak eerst onder de lock een onveranderlijke snapshot (bijv. een lijst met alle benodigde entiteitgegevens), en doe pure berekeningen daarop buiten de lock, bijvoorbeeld met coroutines op `Dispatchers.Default`. Combineer resultaten op een expliciete manier (bijv. per speler in een vaste array-index, daarna in volgorde samenvoegen). Doe dit alleen als een meting op een echt toestel laat zien dat de berekening merkbaar tijd kost (bijv. meerdere milliseconden per refresh). Dan is de overhead te verantwoorden.

Kortom: hier is **sequentieel + minder werk doen** zowel sneller als eenvoudiger dan parallel.

---

## 8. Gefaseerde uitvoering

Doe dit in kleine stappen, steeds met tests en een meting erna:

| Fase | Wijziging | Risico | Bewijs |
|---|---|---|---|
| 0 | Karakteriseringstests, replay-fixture, benchmark | laag | bestaande gedrag vastgelegd, baseline-cijfers |
| 1 | Enums/getypeerde velden in `Entiteit` / `zetTag` | laag–midden (parse-randgevallen) | tests + benchmark |
| 2 | `entiteiten` privé, centrale mutaties, indexen per speler/zone | midden (vergeten index-update) | extra tests voor owner/zone-wissel en reset |
| 3 | Prefixdispatch en goedkopere regex-matching in `verwerk` | midden (logformaat-varianten) | replay-test op echte log |
| 4 | `versie` alleen bij wijziging, eventueel memoization, snapshot/lock in `OverlayService` | midden (cache-invalidatie) | tests voor cache-invalidatie + UI-check |
| 5 | Optionele polish (bijv. `ArrayDeque` voor gebeurtenissen, naamcache) | laag | alleen als meting het rechtvaardigt |

Elke fase kan een eigen commit/PR zijn. Grote herschrijvingen in één keer maken het moeilijk om te zien welke wijziging een gedragsverschil veroorzaakt.

---

## 9. Wat een student hiervan leert

- **Meten vóór optimaliseren.** Weet welke code vaak draait en hoe groot de data is. Optimaliseer de hot path, niet de regel met de meeste regels code.
- **Data modeling.** Strings zijn voor invoer/uitvoer; binnen de domain logic gebruik je enums en getypeerde waarden. Dat is sneller én veiliger.
- **Parse at the boundary.** Zet logtekst één keer om naar getypeerde data; daarna hoef je niet steeds opnieuw te parsen.
- **Encapsulation en invarianten.** Een publieke mutable collectie is een open uitnodiging om een index of cache inconsistent te maken. Eén eigenaar en één mutatiepad maken complexere optimalisaties mogelijk.
- **Caching en invalidatie.** Een cache is alleen zo goed als de garantie dat hij op tijd ongeldig wordt. Een versienummer dat alleen bij echte wijzigingen verandert, is een eenvoudige en controleerbare sleutel.
- **Concurrency.** Parallelisme helpt alleen bij genoeg werk per taak, onafhankelijke data en beheersbare overhead. Een sequentiële gebeurtenissenstroom en kleine collecties zijn geen goede kandidaten.
- **Determinisme.** Vertrouw niet ongemerkt op de iteratievolgorde van een `HashMap`; kies en test een expliciete volgorde.
- **Kleine stappen met tests.** Zo blijft een refactor bewijsbaar gedragsbehoudend.

### Vragen om te controleren of het begrepen is

1. Waarom is `int("DAMAGE")` in een lus duurder dan een veld `schade: Int`, ook al is een `HashMap`-lookup "O(1)"?
2. Noem drie plaatsen waar de huidige code `entiteiten` wijzigt. Waarom is dat een probleem als je `effecten()` gaat cachen?
3. Waarom kun je de regels van `Power.log` niet zomaar parallel verwerken? Geef een concreet voorbeeld met `BLOCK_START` of `ZONE`.
4. Waarom is `zone: Zone?` met `null` ≠ `OVERIG` nodig om `zoneWissel()` exact hetzelfde te laten doen?
5. Welke cache-sleutel heb je nodig voor `effecten(p)` en waarom is alleen `p` niet genoeg?

---

## 10. Uitvoering — wat er nu in de code zit

Dit deel is geschreven nadat het plan is uitgevoerd. Alles hierboven is het plan zoals het was; hier staat wat er werkelijk gebeurd is, en waar en waarom daarvan is afgeweken.

### 10.1 Overzicht per fase

| Fase | Wat er gedaan is | Bestanden |
|---|---|---|
| 0 | Karakteriseringstests, een synthetische replay-log, een vergelijkingstest met de oude code en een benchmark | `app/src/test/java/nl/hsoverlay/spel/*`, `app/src/test/resources/replay/` |
| 1 | Enums `Zone`, `KaartType`, `GetalTag`, `Teller`; tagwaarden worden één keer geparseerd | `spel/SpelStatus.kt` |
| 2 | `entiteiten` en `Entiteit` privé, alle wijzigingen via een klein blok "mutaties", index per eigenaar en zone | `spel/SpelStatus.kt` |
| 3 | `verwerk()` kiest op het begin van de regel de handler; regexes zijn met `^` verankerd | `spel/SpelStatus.kt` |
| 4 | `versie` alleen bij een zichtbare wijziging; in `OverlayService` wordt onder de lock alleen data verzameld en worden de views daarbuiten gebouwd | `spel/SpelStatus.kt`, `OverlayService.kt` |
| 5 | Niet gedaan: er is nog niet gemeten (zie 10.8), dus er is geen reden voor `ArrayDeque` of een naamcache | — |

Alles staat in één werkkopie; er is nog niets gecommit. Wil je per fase kunnen terugkijken, maak dan per fase een commit (sectie 8). Fase 4 zit in twee bestanden en is daardoor het makkelijkst los te splitsen.

### 10.2 Het datamodel (fase 1)

`SpelStatus.kt` is nu in vier blokken ingedeeld: datamodel, toestand + mutaties, logparser, afgeleide gegevens. Het commentaar bovenaan de klasse beschrijft die indeling en het contract.

- **`Zone`** — `DECK, HAND, PLAY, SECRET, GRAVEYARD, OVERIG`. `Entiteit.zone` is `Zone?`: `null` betekent "nog nooit een ZONE gezien", `OVERIG` betekent "een zone die we niet gebruiken" (SETASIDE, REMOVEDFROMGAME, …). Dat onderscheid is nodig voor de telling `in_deck_geschud` (zie 3 en vraag 4 in sectie 9).
- **`KaartType`** — onbekende of ontbrekende typen worden `ONBEKEND`. Er wordt nergens `valueOf` gebruikt, dus een nieuw kaarttype van Blizzard laat de app niet crashen.
- **`GetalTag`** — de tags met een getal die de app leest. De waarden staan in één `IntArray` per entiteit, met de enum-ordinal als index, in plaats van in losse velden. Waarom: elke tag krijgt zo dezelfde setter met wijzigingsdetectie (`zetGetal`), en een nieuwe tag erbij is één regel in de enum. Lezen gaat met `e.getal(GetalTag.HEALTH)`; de compiler controleert de naam, dus een tikfout als `"HEALHT"` kan niet meer.
- **`Teller`** — de tellers per speler (`GETROKKEN`, `SPREUKEN`, `MINIONS_DOOD`, `IN_DECK_GESCHUD`) waren string-sleutels in een `HashMap`; nu is het een `IntArray` per speler.

Afwijkingen van de lijst in sectie 3:

- **`HERO_ENTITY` stond niet in de voorgestelde velden, maar is wel nodig**: `spelerEnHeld()` vindt er de held mee, en zonder deze tag valt "Leven" weg.
- **`TURN`, `PLAYSTATE` en `STATE` worden niet per entiteit opgeslagen.** De oude code bewaarde ze wel, maar las ze nooit terug: alleen het effect telde (`turn`, `resultaat`, `bezig`). Dat effect is gelijk gebleven, inclusief het verschil dat een ongeldige `TURN` wordt genegeerd en een ongeldig ander getal als 0 telt.
- **Onbekende tags worden niet bewaard.** Een test controleert dat ze niets doen, ook geen nieuwe `versie`.

### 10.3 Afscherming en index (fase 2)

- `entiteiten`, `Entiteit` en `spelers` zijn privé. `namen` en `gebeurtenissen` zijn van buiten alleen nog leesbaar (`Map` en `List`); de overlay gebruikte ze al alleen zo.
- Alleen de functies in het blok `// ===== mutaties` passen de toestand aan: `entiteit(id)`, `zetGetal`, `zetType`, `zetCardId`, `markeerAlsUitDeck`, `markeerAlsGemaakt`, `zetBeurtInHand`, `zetGameId`, `zetSpeler`, `zetNaam`, `zetTurn`, `zetBezig`, `zetResultaat`, `tel`, `stem`, `log` en `startSpel` (de oude `reset()`). Zoek je op GitHub wat er met een entiteit gebeurt, dan hoef je alleen dat blok te lezen.
- **De index** is `eigenaar → zone → entiteiten`. Zone en eigenaar veranderen alleen via `verplaats(e) { … }`, en die haalt de entiteit eerst uit de oude bak en zet hem daarna in de nieuwe. Dat werkt ook als `CONTROLLER` pas ná `ZONE` binnenkomt, wat in echte logs bij elke `FULL_ENTITY` gebeurt.

Twee bewuste afwijkingen van sectie 4.2:

- **Eigenaar 0 heeft ook een bak.** Het plan zei: "een entiteit zonder geldige CONTROLLER zit in geen enkele spelersindex". Maar de oude `hand(0)` en `deckGrootte(0)` gaven juist entiteiten zonder `CONTROLLER` terug. Met een bak voor elke eigenaar blijft het gedrag precies gelijk. Er is ook een tweede reden, zie het volgende punt.
- **Betoveringen worden níét per eigenaar opgezocht.** `effecten(p)` toont betoveringen die *vastzitten* (`ATTACHED`) aan de speler of held van `p`, ongeacht wie ze *beheert*. Een bevriezing die jij op de held van de tegenstander zet, heeft jou als eigenaar, maar hoort bij de tegenstander. Daarom kijkt `effecten()` voor betoveringen in de `PLAY`-bakken van álle eigenaren, inclusief 0. Een opzoeking per eigenaar zou zulke betoveringen missen, en de test `effectenInVasteVolgorde` legt dit vast.

`eigenResterend()` loopt over de bakken van één speler. Er komt geen extra teller per kaartnaam bij: het plan zegt "alleen als de meting het nodig maakt".

### 10.4 De logparser (fase 3)

- `verwerk()` zoekt eerst met `indexOf` naar het vaste stuk `GameState.DebugPrintPower() - ` en kiest daarna met `startsWith` de handler (`TAG_CHANGE`, `BLOCK_START`, `SHOW_ENTITY`, …). Pas in de handler draait één regex.
- De regexes zijn dezelfde als voorheen, alleen met `^` ervoor. Java probeert een patroon dat met `^` begint alleen op positie 0, dus het zoeken door de hele regel en de controle `range.first == 0` achteraf zijn niet meer nodig. (`matchAt` zou ook kunnen, maar `^` werkt in elke Kotlin-versie en leest makkelijker.)
- De regel `GameState.DebugPrintGame() - PlayerID=…` wordt alleen nog met de regex bekeken als het vaste stuk erin staat. Vroeger draaide die regex op elke regel.
- De regels voor `huidige` (de entiteit waar losse `tag=`-regels bij horen) zijn gelijk gebleven: elke andere regelsoort, ook een onbekende (`META_DATA`, `SUB_SPELL_START`, …), maakt `huidige` leeg.

### 10.5 `versie`, caches en de lock (fase 4)

**`versie`** wordt alleen nog in `wijzig()` opgehoogd, en die wordt alleen aangeroepen als een mutatie echt iets verandert. Het contract staat bovenaan `SpelStatus`: *blijft `versie` gelijk, dan geven alle queries hetzelfde resultaat*. Bronnen van een wijziging die makkelijk te vergeten zijn, en die dus allemaal `wijzig()` aanroepen:

- `ik` (na de stemronde), `turn`, `resultaat`, `bezig`, `gameId`;
- namen, ook als `verwijzing()` een onbekende naam aan een speler koppelt (de oude code verhoogde `versie` bij een naamregel helemaal niet, terwijl de naam in de overlay staat);
- `cardId`, `herkomst`, `gemaaktDoor` en `beurtInHand`, want die zijn allemaal in de hand te zien;
- een nieuwe entiteit, de tellers, de lijst met gespeelde kaarten en het gebeurtenissenlog.

De vergelijkingstest controleert dit contract na elke regel: verandert `versie` niet, dan moet alles wat de publieke functies teruggeven gelijk zijn aan de vorige regel.

**Caches zijn er niet gekomen**, en dat volgt de regels in 6.2. Na de index is elke query een paar bakken doorlopen. De overlay roept per verversing elke query hooguit één keer aan (alleen `statistieken` vraagt ook de grootte van de hand en het deck op, en dat is nu de grootte van een bak). Tussen twee verversingen is `versie` bijna altijd veranderd, en dan is een cache toch ongeldig. Een cache zou dus vooral extra code opleveren die synchroon moet blijven. Laat de benchmark iets anders zien, dan kan het patroon uit 6.2 er zo bij, met `versie` als sleutel.

**`OverlayService.toon()`**: onder de lock wordt nu alleen een lijst `Regel(tekst, kleur, kopje)` gevuld. `removeAllViews()` en het maken van de `TextView`s gebeuren daarna, buiten de lock. `toonDeck`, `toonTegenstander` en `toonEffecten` zijn verder ongewijzigd; ze vullen nu die lijst in plaats van direct views toe te voegen.

Een kleine extra in `toon()`: hij onthoudt behalve de `versie` ook welk `SpelStatus`-object hij liet zien. Bij een nieuw logbestand maakt de lees-thread een nieuwe `SpelStatus` met `versie` 0. Omdat `versie` nu langzamer stijgt, zou die toevallig gelijk kunnen worden aan de laatst getoonde versie van het vorige object, en dan bleef het oude beeld staan.

### 10.6 Vaste volgorde

| Wat | Volgorde |
|---|---|
| `hand(p)` | op `ZONE_POSITION`, bij gelijke positie op entiteit-id |
| `effecten(p).geheimen` | op entiteit-id |
| `effecten(p).betoveringen` | op entiteit-id van de eerste betovering met die naam |
| `effecten(p).wapen` | bij meer dan één wapen in `PLAY` het wapen met het hoogste entiteit-id |

Bij kleine id's liep de oude `HashMap<Int, …>` toevallig ook op id, dus in de praktijk verandert er bijna niets. Het verschil zie je pas bij veel entiteiten of verspreide id's; de test `effectenInVasteVolgorde` is zo'n geval, en die zou op de oude code falen.

### 10.7 Bestaande eigenaardigheden, bewust niet veranderd

Een refactor hoort het gedrag niet te veranderen. Wat hieronder staat, is gevonden en vastgelegd, maar niet "gerepareerd". Doe dat in een aparte wijziging, met een eigen test.

- **`FULL_ENTITY - Updating Entity=<naam>` waarvan de entiteit niet te bepalen is, laat `huidige` staan.** De `tag=`-regels die erna komen, landen dan op de vórige entiteit. De test `fullEntityZonderBekendeEntiteitHoudtVorigeVast` laat het zien.
- **`R_FULL` verwacht `Entity=`.** Als een Hearthstone-versie `FULL_ENTITY - Updating [entityName=…] CardID=…` schrijft, zonder `Entity=`, wordt die regel overgeslagen, net als vroeger. Controleer dit met een echte log.
- **Het afknippen van witruimte gebeurt nu met `trim()`** in plaats van `\s*` met `trimEnd()`. Alleen bij ongebruikelijke Unicode-spaties aan het begin van een regel zou dat anders uitpakken.

### 10.8 Tests en meten

Nieuwe en gewijzigde testbestanden in `app/src/test/java/nl/hsoverlay/spel/`:

| Bestand | Wat het doet |
|---|---|
| `SpelStatusTest.kt` | ongewijzigd; moet nog steeds slagen |
| `KarakteriseringTest.kt` | de randgevallen uit sectie 2 (geen of een onbekende zone, `CONTROLLER` die wisselt, `SHOW_ENTITY` die later een `cardId` geeft, ongeldige getallen, `CREATE_GAME` halverwege, onbekende regelsoorten, `p == null`) plus de nieuwe afspraken over volgorde en `versie` |
| `VergelijkingsTest.kt` | speelt elke regel af op de nieuwe code én op de oude (`OudeSpelStatus`) en eist na elke regel dezelfde publieke resultaten; controleert ook het `versie`-contract. Invoer: alle `*.log` in `src/test/resources/replay/` plus 80 willekeurige logs met vaste seeds |
| `OudeSpelStatus.kt` | de oude `SpelStatus`, alleen hernoemd en met de twee volgordekeuzes van 10.6 (gemarkeerd met `AANGEPAST`). Alleen voor de vergelijkingstest |
| `TestKaarten.kt` | gedeelde testkaarten en hulpfuncties |
| `SpelStatusBenchmark.kt` | meting zonder tijdsgrenzen; draait alleen met `HS_BENCH=1` |

**Over de replay-log:** `replay/synthetisch-potje.log` is **met de hand geschreven** in het formaat van Hearthstone. Het is geen opname. Er zitten twee potjes in, met trekken, mulligan, De Munt, een geheim, een wapen, een quest, betoveringen, een kaart die in het deck geschud wordt, `CHANGE_ENTITY`, `HIDE_ENTITY` en ruis (PowerTaskList, DebugPrintOptions, META_DATA, …). De test `synthetischPotjeRaaktAlleGevallen` controleert dat al die gevallen ook echt geraakt worden. Een echte log blijft het belangrijkste ontbrekende stuk:

1. Kopieer een `Power.log` van een volledig potje.
2. Vervang de BattleTags (`Naam#1234`) en de `GameAccountId=[hi=… lo=…]`-waarden door nepwaarden. Doe dat overal hetzelfde, want de parser koppelt spelers op naam.
3. Zet het bestand als `*.log` in `app/src/test/resources/replay/`. `VergelijkingsTest` pakt het vanzelf op.

**`OudeSpelStatus` is tijdelijk.** Verwijder hem als de refactor gemerged is en er een echte log in `replay/` staat met een vastgelegde verwachte uitkomst (een "golden file"). Tot dan is hij het sterkste bewijs dat het gedrag gelijk is gebleven.

**De tests zijn nog niet gedraaid.** In de omgeving waar deze refactor gemaakt is, was er geen Android SDK en mocht er geen Kotlin-compiler draaien. De code is dus ook nog niet gecompileerd. De GitHub-workflow draait bij elke push `./gradlew testDebugUnitTest assembleRelease`. Lokaal:

```bash
./gradlew testDebugUnitTest
# alleen de vergelijking met de oude code:
./gradlew testDebugUnitTest --tests '*VergelijkingsTest*'
```

Faalt de vergelijkingstest, dan staat in de melding het regelnummer, de regel zelf en (bij willekeurige logs) de seed. Zo kun je het geval precies naspelen.

**Meten.** Er zijn nog geen cijfers. Draai de benchmark op deze code en op de oude: de benchmark gebruikt alleen functies die vroeger ook al bestonden, dus je kunt het bestand op commit `fe97018` zetten. Vul daarna de tabel in, bijvoorbeeld in de PR-beschrijving:

```bash
HS_BENCH=1 ./gradlew testDebugUnitTest --tests '*SpelStatusBenchmark*' -i | grep BENCH
```

| Meting | Vóór (fe97018) | Na |
|---|---|---|
| `verwerk`: heel potje | nog te meten | nog te meten |
| `eigenResterend()` | nog te meten | nog te meten |
| `effecten(2)` | nog te meten | nog te meten |
| `statistieken(2)` | nog te meten | nog te meten |
| alles voor één verversing | nog te meten | nog te meten |

Let er bij het lezen op dat een meting op de pc iets anders is dan op een telefoon. Voor de vraag "is het snel genoeg" telt de telefoon.

### 10.9 Afwijkingen van het plan, kort

1. `HERO_ENTITY` toegevoegd aan de getypeerde tags (10.2).
2. `TURN`/`PLAYSTATE`/`STATE` en onbekende tags worden niet bewaard (10.2).
3. Getallen in een `IntArray` per `GetalTag` in plaats van losse velden (10.2).
4. Eigenaar 0 heeft een eigen bak, en betoveringen worden over alle eigenaren gezocht (10.3).
5. Geen caches voor afgeleide gegevens (10.5).
6. `toon()` onthoudt ook welk `SpelStatus`-object getoond is (10.5).
7. Geen echte `Power.log`, maar een synthetische, plus een vergelijkingstest met de oude code (10.8).
8. Fase 5 overgeslagen: er is nog niet gemeten (10.1).
