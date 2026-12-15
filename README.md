# Deck-tracker overlay voor Hearthstone op Android

Een zwevend venster boven Hearthstone met drie tabbladen:

- **Deck**: resterende kaarten met de kans om ze te trekken, kaarten die in je deck geschud zijn, en je hand
- **Tegenst.**: hand van de tegenstander (op welke beurt getrokken, of gemaakt door welke kaart), gespeelde kaarten, leven, mana en meer
- **Effecten**: geheimen en quests (met voortgang), wapens, actieve betoveringen op held of speler, statistieken (getrokken, spreuken, gestorven minions, vermoeidheid, lijken) en de laatste gebeurtenissen

De app leest het logbestand dat Hearthstone zelf schrijft. Er wordt niets in het spel aangepast.

## 1. APK bouwen

**Android Studio:** open deze map, wacht tot Gradle klaar is, sluit je telefoon aan en druk op ▶ Run.
Of kies *Build → Build APK(s)* en zet de APK zelf op je telefoon.

**GitHub:** zet deze map in een repository. De workflow in `.github/workflows/build.yml` bouwt bij elke push
een APK. Je vindt die onder *Actions → laatste run → deck-tracker-apk*.

## 2. Instellen op je telefoon (in de app staan dezelfde stappen)

1. **Shizuku**: installeer Shizuku uit de Play Store en start het via *Draadloze foutopsporing*
   (de uitleg staat in Shizuku zelf). Tik in de app op *Toestemming geven*.
   Na een herstart van je telefoon moet je Shizuku opnieuw starten.
2. **Logging aanzetten**: tik op de knop en sluit Hearthstone daarna helemaal af. Start het opnieuw.
3. **Weergeven over andere apps**: toestaan.
4. **Deck**: kopieer je deck in Hearthstone en plak het in de app. Of laat *automatisch herkennen* aan.
5. **Overlay starten** en Hearthstone openen.

Sleep het venster aan de titel. Tik op de titel om het in te klappen. Met ✕ of de melding stop je de overlay.

## Problemen

- **"Geen Power.log"**: gebruik de knop *Diagnose*. Staat er geen `Logs`-map, dan heeft Hearthstone
  log.config niet opgepakt: herstart het spel helemaal. Blijft het leeg, dan schrijft deze versie van
  Hearthstone geen logs op Android. Dan kan geen enkele tracker werken.
- **Shizuku werkt niet meer**: na een herstart van je telefoon moet je het opnieuw starten.
- **Kaart-ID's in plaats van namen**: de kaartdata (HearthstoneJSON) kon niet gedownload worden. Controleer je internet.

## Code

- `spel/SpelStatus.kt`: verwerkt Power.log (puur Kotlin, met unit tests in `app/src/test`).
  Hoe hij in elkaar zit en waarom, staat in `spelstatus-refactor-uitleg.md`
- Tests: `./gradlew testDebugUnitTest`. Een geanonimiseerde `Power.log` in
  `app/src/test/resources/replay/` wordt automatisch als replay-test gebruikt
- `spel/DeckCode.kt`: deckcodes decoderen
- `HsLogs.kt` / `Shell.kt`: logbestanden lezen via Shizuku
- `KaartDB.kt`: kaartnamen en -kosten
- `OverlayService.kt`: het zwevende venster
- `MainActivity.kt`: het instelscherm
