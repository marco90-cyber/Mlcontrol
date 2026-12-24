# MLControl

Controlla il tuo telefono Android da un altro telefono o dal browser del PC.

- **Questo telefono**: accendi il server, concedi i permessi e leggi indirizzo e chiave.
- **Controlla**: inserisci indirizzo e chiave sull'altro telefono.
- **Dal PC**: apri `http://indirizzo:8765` e scrivi la chiave.

Mostra batteria, memoria, rete, posizione, utilizzo delle app; fa suonare il telefono e invia avvisi
(batteria scarica o carica, surriscaldamento, memoria quasi piena, cambio rete o posizione).

Con **Avvio automatico** il server riparte dopo l'accensione (al primo sblocco).

Con **Accesso ai file** (spento di base) puoi sfogliare, caricare, scaricare, rinominare ed eliminare.

Con **Fotocamera da remoto** (spenta di base) puoi guardare dalle fotocamere; sul telefono compare una
notifica mentre è in uso. Dopo un avvio automatico va prima aperta l'app.

## Comandi

Torcia, vibrazione, volume, messaggi (anche letti ad alta voce) e registro degli accessi.
Il **microfono dal vivo** è spento di base e mostra una notifica mentre è in ascolto.

## Aggiornamento da remoto

Da Android 12, dalla pagina web (Comandi) o dall'altro telefono (Controllo) si può aggiornare
MLControl senza toccare il telefono. Sul telefono serve una volta sola il permesso di installare app.

## Più telefoni, camera, permessi

- Dal client si salvano più telefoni, ognuno con indirizzo di casa e Tailscale.
- Camera: zoom, esposizione, saturazione, contrasto e rotazione.
- Alla prima accensione del server i permessi vengono chiesti uno dopo l'altro.

## Categorie

Network Center (rete mobile e Wi-Fi, indirizzi, USB e tethering, ping, test, velocità, traffico,
disconnessioni), File Manager con anteprime e analisi dello spazio, Server Center (stato, riavvio
del servizio, registri, rapporto, avvisi), Camera (anche con fuoco manuale), Comandi.

## Sorveglianza, schermo e app

- Sorveglianza: avviso se la fotocamera vede movimento o il microfono sente rumore.
- Schermo da remoto con il servizio di Accessibilità (Android 11+).
- App: apri, installa, disinstalla; per cache e dati apre la pagina di sistema.

## Aggiornamenti

In Impostazioni l'app controlla le Release di GitHub, scarica la versione nuova e la installa.

## Licenza e crediti

GPL-3.0 (vedi `LICENSE`). La gestione file è adattata da [Homedroid](https://github.com/sudiptacmd/homedroid)
di Sudipta Goswami, a cui si ispira anche la grafica del pannello web.

Per ora funziona sulla rete di casa; il collegamento è in HTTP, da usare solo su reti di cui ti fidi
(da fuori: Tailscale). Sul telefono controllato resta sempre una notifica visibile.
