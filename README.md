# RandomRingtone

App Android in Kotlin (**100% offline**, zero pubblicità, zero tracker) che ruota automaticamente la suoneria dopo ogni chiamata o ogni 24 ore.

*Free, open-source, 100% offline Android app that automatically rotates your ringtone after every call or daily.*

## Funzionalità (v3.1)
- **3 modalità di rotazione:** Ciclo (tutte le tracce senza ripetizioni), Ordine fisso e Casuale.
- **Lista libera:** aggiungi file `.m4a`, `.mp3`, `.ogg`, `.wav` tramite Storage Access Framework e attivali/disattivali singolarmente.
- **Taglierina audio offline:** forma d'onda locale, anteprima del tratto scelto e salvataggio con sostituzione o copia.
- **Sezione Notifiche separata:** disattivata di default; può seguire la lista suonerie o usare una lista dedicata.
- **Cambio automatico giornaliero (~24h):** si riattiva automaticamente dopo il riavvio del telefono.
- **Material 3** con tema chiaro/scuro.

## Privacy e permessi
Nel `AndroidManifest.xml` **non esiste il permesso `INTERNET`** e `allowBackup` è impostato su `false`. Sono dichiarati solo 3 permessi locali:
- `READ_PHONE_STATE` — legge solo gli stati di chiamata (`RINGING`, `OFFHOOK`, `IDLE`) per cambiare la suoneria a fine chiamata.
- `RECEIVE_BOOT_COMPLETED` — riattiva il timer giornaliero e azzera lo stato chiamata dopo un riavvio o un aggiornamento dell'app.
- `WRITE_SETTINGS` — permette di impostare la suoneria predefinita tramite `RingtoneManager`.

## Note di compatibilità
- Android 10+ (`minSdk 29`).
- Se il telefono blocca il cambio automatico a schermo spento, imposta la batteria su *Nessuna restrizione* e consenti l'*Avvio automatico* nelle impostazioni di sistema.
- **Dual SIM:** Android permette alle app di cambiare solo la suoneria principale di sistema.
- Le chiamate VoIP di app esterne non attivano l'evento `PHONE_STATE` del sistema telefonico.

## Installazione / Build locale
- **APK pronto:** scaricalo dalla sezione **Releases** di questo repository.
- **Da sorgente:** apri la cartella in **Android Studio**, attendi *Gradle Sync* ed esegui *Build → Generate App Bundles or APKs → Generate APKs* (oppure *Generate Signed App Bundle or APK*).

## Licenza
Rilasciato sotto licenza [MIT](LICENSE).