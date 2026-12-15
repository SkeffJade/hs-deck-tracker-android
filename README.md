# Deck-tracker overlay voor Hearthstone op Android

Een zwevend venster boven Hearthstone met drie tabbladen:

- **Deck**: resterende kaarten met de kans om ze te trekken, kaarten die in je deck geschud zijn, en je hand
- **Tegenst.**: hand van de tegenstander (op welke beurt getrokken, of gemaakt door welke kaart), gespeelde kaarten, leven, mana en meer
- **Effecten**: geheimen en quests (met voortgang), wapens, actieve betoveringen op held of speler, statistieken (getrokken, spreuken, gestorven minions, vermoeidheid, lijken) en de laatste gebeurtenissen

De app leest het logbestand dat Hearthstone zelf schrijft. Er wordt niets in het spel aangepast.

## 1. APK bouwen

**Android Studio:** open deze map, wacht tot Gradle klaar is, sluit je telefoon aan en druk op ▶ Run.
Of kies *Build → Build APK(s)* en zet de APK zelf op je telefoon.

**GitHub:** elke wijziging op `main` wordt een release met een ondertekende APK
(*Releases* rechts op de repositorypagina). Andere branches worden getest en gebouwd door `build.yml`.

## 2. Instellen op je telefoon (in de app staan dezelfde stappen)

1. **Shizuku**: installeer Shizuku uit de Play Store en start het via *Draadloze foutopsporing*
   (de uitleg staat in Shizuku zelf). Tik in de app op *Toestemming geven*.
   Na een herstart van je telefoon moet je Shizuku opnieuw starten.
2. **Logging aanzetten**: tik op de knop en sluit Hearthstone daarna helemaal af. Start het opnieuw.
3. **Weergeven over andere apps**: toestaan.
4. **Deck**: kopieer je deck in Hearthstone en plak het in de app. Of laat *automatisch herkennen* aan.
5. **Overlay starten** en Hearthstone openen.

Sleep het venster aan de titel. Tik op de titel om het in te klappen. Met ✕ of de melding stop je de overlay.

## Automatisch repareren en updaten

```
app ziet fout ──> issue met label auto-fout ──> Claude: test + reparatie ──> alle tests en build OK?
                                                                               │ ja
app installeert nieuwe versie (via Shizuku) <── release met ondertekende APK <─┘
```

- **Fouten die de app zelf ziet:** crashes, Power.log-regels waarop de parser vastloopt, en
  tellingen die aan het eind van een potje niet kloppen (bijvoorbeeld een kaart die vaker uit je
  deck komt dan in je deckcode staat). Elke fout wordt één keer per versie gemeld, en hooguit 5 per dag.
  Spelersnamen en account-ID's worden uit het log-fragment gehaald.
- **Reparatie** (`.github/workflows/automatisch-repareren.yml`): Claude schrijft eerst een test die de
  fout nabootst en repareert dan de code. De workflow draait daarna zelf alle tests en de build. Alleen
  als die slagen, gaat de wijziging naar `main`. Anders krijgt de issue het label `reparatie-mislukt`.
  Alleen issues die jij (de eigenaar) maakt, worden opgepakt.
- **Release** (`.github/workflows/release.yml`): elke wijziging op `main` wordt getest, ondertekend en
  gepubliceerd als release `v<nummer>`. Falen de tests na een gewone push, dan wordt ook dat als fout gemeld.
- **Update in de app:** elk half uur, en nooit midden in een potje.

### Eenmalig instellen

1. **Secrets in GitHub** (*Settings → Secrets and variables → Actions*):
   - `ANTHROPIC_API_KEY`: een API-sleutel van console.anthropic.com. Of `CLAUDE_CODE_OAUTH_TOKEN`:
     maak die met `claude setup-token` als je met een Claude-abonnement wilt werken.
   - De vaste ondertekensleutel (zonder vaste sleutel weigert Android updates). Die maak je zo:
     1. Maak een fine-grained token voor alleen deze repository met het recht *Secrets: Read and write*.
     2. Zet dat token als secret `SLEUTEL_TOKEN`.
     3. Ga naar *Actions → Ondertekensleutel maken → Run workflow*. De sleutel wordt in GitHub gemaakt
        en als secrets opgeslagen; daarna start de eerste release vanzelf.
     4. Verwijder `SLEUTEL_TOKEN` en het token weer.
2. **In de app** (stap 6): maak een *fine-grained token* voor alleen deze repository, met de rechten
   *Contents: Read-only* en *Issues: Read and write*, en plak die in de app.
3. **Eén keer opnieuw installeren:** een APK van vóór de vaste sleutel moet je eerst verwijderen.
   Installeer daarna de nieuwste release. Vanaf dan gaat het vanzelf.

Elke reparatie kost API-tegoed (één Claude-sessie per fout). Zet *Fouten automatisch melden* in de app
uit als je dat niet wilt.

## Problemen

- **"Geen Power.log"**: gebruik de knop *Diagnose*. Staat er geen `Logs`-map, dan heeft Hearthstone
  log.config niet opgepakt: herstart het spel helemaal. Blijft het leeg, dan schrijft deze versie van
  Hearthstone geen logs op Android. Dan kan geen enkele tracker werken.
- **De overlay loopt niet live mee**: tik in de app op *Live-test (30 seconden)*, ga naar Hearthstone
  en speel een paar kaarten. De uitslag zegt of het logbestand live wordt bijgewerkt, of dat logcat
  gebruikt wordt. De overlay kiest zelf de snelste bron; onderaan het venster staat welke
  (*Live via logbestand* of *Live via logcat*). Na een update van de app moet je Hearthstone soms
  één keer opnieuw starten, omdat de logging-instellingen dan zijn aangepast.
- **Shizuku werkt niet meer**: na een herstart van je telefoon moet je het opnieuw starten.
- **Kaart-ID's in plaats van namen**: de kaartdata (HearthstoneJSON) kon niet gedownload worden. Controleer je internet.

## Code

- `spel/SpelStatus.kt`: verwerkt Power.log en controleert de status (puur Kotlin, met unit tests in `app/src/test`)
- `spel/LogFragment.kt`: geanonimiseerd log-fragment voor foutmeldingen
- `FoutMelder.kt` / `GitHub.kt` / `Updater.kt` / `App.kt`: fouten melden en zelf bijwerken
- `spel/DeckCode.kt`: deckcodes decoderen
- `HsLogs.kt` / `Shell.kt`: logbestanden lezen via Shizuku
- `KaartDB.kt`: kaartnamen en -kosten
- `OverlayService.kt`: het zwevende venster
- `MainActivity.kt`: het instelscherm
