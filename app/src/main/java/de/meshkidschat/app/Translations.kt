package de.meshkidschat.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * App-Sprache (Deutsch / English). Der Zustand ist ein Compose-State: Beim Wechsel zeichnet sich die
 * Oberfläche sofort neu. Gespeichert wird in eigenen SharedPreferences.
 */
object AppLanguage {
    private const val PREFS = "meshkids_i18n"
    private const val KEY_LANG = "language"
    private var initialized = false

    /** "de" oder "en" */
    var current: String by mutableStateOf("de")
        private set

    /** true, sobald die Sprache bewusst gewählt (oder beim ersten Admin-Öffnen bestätigt) wurde. */
    var isChosen: Boolean by mutableStateOf(false)
        private set

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANG, null)
        if (saved == "de" || saved == "en") {
            current = saved
            isChosen = true
        } else {
            current = if (Locale.getDefault().language == "en") "en" else "de"
            isChosen = false
        }
        initialized = true
    }

    fun set(context: Context, language: String) {
        val lang = if (language == "en") "en" else "de"
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, lang).apply()
        current = lang
        isChosen = true
        initialized = true
    }

    /** Übernimmt die aktuell angezeigte Sprache als gewählt (z. B. nach der ersten PIN-Eingabe). */
    fun confirmCurrent(context: Context) {
        if (!isChosen) set(context, current)
    }
}

/**
 * Übersetzt einen deutschen Text. Platzhalter {0}, {1}, … werden durch [args] ersetzt.
 * Fehlt eine Übersetzung, wird der deutsche Text verwendet.
 */
fun tr(key: String, vararg args: Any?): String {
    var out = if (AppLanguage.current == "en") (EN_TEXTS[key] ?: key) else key
    for (i in args.indices) {
        out = out.replace("{" + i + "}", args[i]?.toString() ?: "")
    }
    return out
}

private val EN_TEXTS: Map<String, String> = mapOf(
    "Keine aktive Verbindung zum Funkgerät ({0})." to "No active connection to the radio ({0}).",
    "Noch keine gültige Akku-Antwort vom Funkgerät erhalten." to "No valid battery response received from the radio yet.",
    " (vor {0}s aktualisiert)" to " (updated {0}s ago)",
    "Akkustand: {0}% ({1}){2}" to "Battery level: {0}% ({1}){2}",
    "Funkgerät-Akku" to "Radio battery",
    "Zurück" to "Back",
    "Meine Nachrichten" to "My messages",
    "Funkgerät bereit" to "Radio ready",
    "Akku nicht verfügbar" to "Battery not available",
    "Akku {0} Prozent" to "Battery {0} percent",
    "Admin-Einstellungen" to "Admin settings",
    "Noch keine Chats freigegeben" to "No chats enabled yet",
    "Bitte den Admin, oben rechts auf das Zahnrad zu tippen, um Kontakte oder Gruppenchats freizugeben." to "Please ask the admin to tap the gear icon at the top right to enable contacts or group chats.",
    "NEU" to "NEW",
    "Gruppenchat" to "Group chat",
    "Tippe hier zum Schreiben!" to "Tap here to write!",
    "Link erkannt" to "Link detected",
    "Link kopieren" to "Copy link",
    "Schließen" to "Close",
    "Antwort an {0}" to "Reply to {0}",
    "Nachricht: {0}" to "Message: {0}",
    "Antwort an {0}..." to "Reply to {0}...",
    "Senden" to "Send",
    "Abbrechen" to "Cancel",
    "Nachricht" to "Message",
    "Text kopiert" to "Text copied",
    "Name kopiert" to "Name copied",
    "Kopieren" to "Copy",
    "Antworten" to "Reply",
    "Scope / Region: Standard (kein Scope gesetzt)" to "Scope / region: default (no scope set)",
    "Mesh aktiv" to "Mesh active",
    "Sende / warte auf Repeater..." to "Sending / waiting for repeater...",
    "Gesendet (Gruppe)" to "Sent (group)",
    "Zugestellt" to "Delivered",
    "Nicht gesendet – nicht am Roomserver angemeldet" to "Not sent – not logged in to the room server",
    "Keine Zustellbestätigung" to "No delivery confirmation",
    "Nicht gesendet" to "Not sent",
    "Warte auf Zustellbestätigung..." to "Waiting for delivery confirmation...",
    "Ungelesene Nachrichten" to "Unread messages",
    "Wiederholen" to "Retry",
    "Nachricht an {0}..." to "Message to {0}...",
    "Zu viele Fehlversuche. Bitte in {0} Sek. erneut versuchen." to "Too many failed attempts. Please try again in {0} sec.",
    "Bitte zuerst eine eigene Admin-PIN (4–12 Ziffern) festlegen." to "Please set your own admin PIN (4–12 digits) first.",
    "Bitte die neue Admin-PIN zur Bestätigung erneut eingeben." to "Please enter the new admin PIN again to confirm.",
    "Die beiden PINs stimmen nicht überein. Bitte neu starten." to "The two PINs do not match. Please start over.",
    "PIN konnte nicht gespeichert werden." to "The PIN could not be saved.",
    "Falsche PIN! (Versuch {0})" to "Wrong PIN! (attempt {0})",
    "Admin-PIN festlegen" to "Set admin PIN",
    "Admin-Bereich schützen" to "Protect admin area",
    "Noch keine Admin-PIN gesetzt. Bitte eigene PIN (4–12 Ziffern) festlegen:" to "No admin PIN set yet. Please set your own PIN (4–12 digits):",
    "Bitte gewählte Admin-PIN wiederholen:" to "Please repeat the chosen admin PIN:",
    "Bitte Admin-PIN eingeben:" to "Please enter the admin PIN:",
    "Hinweis: Den Admin-Bereich richtet beim ersten Öffnen ein, wer ihn zuerst öffnet – bitte direkt nach der Installation festlegen." to "Note: Whoever opens the admin area first sets it up – please set it right after installation.",
    "Löschen" to "Delete",
    "Speichern" to "Save",
    "Weiter" to "Next",
    "Entsperren" to "Unlock",
    "Roomserver freischalten" to "Enable room server",
    "Passwort für „{0}“. " to "Password for “{0}”. ",
    "Vorbelegt ist das übliche Gastpasswort „{0}“. " to "The usual guest password “{0}” is pre-filled. ",
    "Bei Bedarf ändern; leer = ohne Passwort." to "Change if needed; empty = no password.",
    "Passwort (max. 15 Zeichen)" to "Password (max. 15 characters)",
    "Verbergen" to "Hide",
    "Anzeigen" to "Show",
    "Roomserver-Passwort gelöscht. Ohne Passwort ist keine Anmeldung möglich." to "Room server password deleted. Without a password, login is not possible.",
    "Gespeichertes Passwort löschen" to "Delete saved password",
    "Roomserver freigegeben, Anmeldung läuft …" to "Room server enabled, logging in …",
    "Passwort konnte nicht sicher gespeichert werden." to "The password could not be stored securely.",
    "Freischalten & anmelden" to "Enable & log in",
    "Admin-PIN ungültig" to "Admin PIN invalid",
    "Kanal {0} freigegeben" to "Channel {0} enabled",
    "Region / Scope für {0}" to "Region / scope for {0}",
    "Scope eintippen oder wählen (z. B. de-nw, ruhrgebiet)" to "Type or choose a scope (e.g. de-nw, ruhrgebiet)",
    "Scope '{0}' für Kanal {1} gespeichert." to "Scope '{0}' saved for channel {1}.",
    "Kanal {0} ohne Scope freigegeben." to "Channel {0} enabled without scope.",
    "Kanal {0} auf Standard (ohne Scope) zurückgesetzt." to "Channel {0} reset to default (no scope).",
    "Ohne Scope" to "No scope",
    "1. MeshCore Funkgerät koppeln ({0})" to "1. Pair MeshCore radio ({0})",
    "Verbindungsart: BLE" to "Connection type: BLE",
    "Verbindungsart: WLAN (TCP)" to "Connection type: Wi-Fi (TCP)",
    "WLAN (TCP)" to "Wi-Fi (TCP)",
    "Lokale IP-Adresse oder Hostname" to "Local IP address or hostname",
    "z. B. 192.168.178.50 oder meshcore.local" to "e.g. 192.168.178.50 or meshcore.local",
    "Sicherheitshinweis: Bitte nur im lokalen Heimnetz verwenden und Port 5000 nicht per Portweiterleitung öffnen (keine Verschlüsselung/Anmeldung). Für unterwegs ein VPN (z. B. WireGuard oder Tailscale) nutzen." to "Security note: Please use only in your local home network and do not open port 5000 via port forwarding (no encryption/login). Use a VPN (e.g. WireGuard or Tailscale) when away from home.",
    "Bitte einen gültigen Port (1–65535, Standard 5000) eingeben." to "Please enter a valid port (1–65535, default 5000).",
    "Bitte eine lokale IP-Adresse oder einen Hostnamen eingeben." to "Please enter a local IP address or hostname.",
    "WLAN-Ziel gespeichert und Verbindung gestartet." to "Wi-Fi target saved and connection started.",
    "Verbinden" to "Connect",
    "Gerätesignal (Advert) gesendet." to "Device signal (advert) sent.",
    "Verbindung getrennt und Hintergrunddienst beendet." to "Disconnected and background service stopped.",
    "Trennen" to "Disconnect",
    "Bitte Bluetooth-Berechtigungen erteilen..." to "Please grant Bluetooth permissions...",
    "BLE-Suche läuft (8 Sek.)..." to "BLE scan running (8 sec.)...",
    "BLE suchen" to "Scan BLE",
    "Advert senden" to "Send advert",
    "2. Kontakte & Alias-Namen (z. B. Mama, Papa)" to "2. Contacts & alias names (e.g. Mom, Dad)",
    "Kontakte vom Funkgerät laden" to "Load contacts from radio",
    "Kontakte filtern (Name oder Hex)..." to "Filter contacts (name or hex)...",
    "◀ Zurück" to "◀ Back",
    "Seite {0} / {1} ({2} Kontakte)" to "Page {0} / {1} ({2} contacts)",
    "Weiter ▶" to "Next ▶",
    "Keine Kontakte gefunden." to "No contacts found.",
    " • Roomserver" to " • Room server",
    "Passwort / Anmelden" to "Password / log in",
    "Alias für Kontakt gespeichert." to "Alias for contact saved.",
    "Alias (z. B. Mama) – wird beim Verlassen gespeichert" to "Alias (e.g. Mom) – saved when you leave the field",
    "Zusätzliche Alias-Namen nur für Gruppenchats (ohne Geräte-Kontakt)" to "Additional alias names for group chats only (without device contact)",
    "Falls ein Absender aus dem Chat nicht in der Geräte-Kontaktliste steht, hier Namen aus dem Chat und Alias eintragen." to "If a sender from the chat is not in the device contact list, enter the chat name and an alias here.",
    "Name aus dem Chat (z. B. NW-E-4711)" to "Name from the chat (e.g. NW-E-4711)",
    "Gewünschter Alias (z. B. Dieter)" to "Desired alias (e.g. Dieter)",
    "Gruppen-Alias '{0}' für '{1}' gespeichert." to "Group alias '{0}' saved for '{1}'.",
    "Hinzufügen" to "Add",
    "Chat-Name: {0}" to "Chat name: {0}",
    "Gruppen-Alias für '{0}' entfernt." to "Group alias for '{0}' removed.",
    "3. Gruppenchat / Kanäle aus Gerät übernehmen" to "3. Import group chat / channels from device",
    "Kanäle werden nur aus dem Funkgerät ausgelesen und nicht neu angelegt oder überschrieben. Du kannst hier einen Alias vergeben und den Chat freigeben." to "Channels are only read from the radio and are not created or overwritten. You can assign an alias here and enable the chat.",
    "Kanäle werden aus dem Funkgerät geladen..." to "Loading channels from the radio...",
    "Kanäle aus Gerät laden" to "Load channels from device",
    "Noch keine Kanäle vom Gerät übernommen. Bitte mit Funkgerät verbinden und auf 'Kanäle aus Gerät laden' tippen." to "No channels imported from the device yet. Please connect to the radio and tap 'Load channels from device'.",
    "Kanäle filtern (Name, Scope oder Nr.)..." to "Filter channels (name, scope or no.)...",
    "Seite {0} / {1} ({2} Kanäle)" to "Page {0} / {1} ({2} channels)",
    "Keine Kanäle gefunden." to "No channels found.",
    "Kanal {0}: {1}" to "Channel {0}: {1}",
    "Gerätekanal: {0} • {1}" to "Device channel: {0} • {1}",
    "Alias für Kanal {0} gespeichert." to "Alias for channel {0} saved.",
    "Alias (z. B. Familie) – wird beim Verlassen gespeichert" to "Alias (e.g. Family) – saved when you leave the field",
    "Region / Scope für Kanal {0}" to "Region / scope for channel {0}",
    "Scope für Kanal {0} gespeichert." to "Scope saved for channel {0}.",
    "4. Anzeigename des Kindes im Mesh" to "4. Child's display name in the mesh",
    "Aktueller Node-Name im Gerät: {0}" to "Current node name on the device: {0}",
    "Aktueller Node-Name im Gerät: wird bei Verbindung ausgelesen..." to "Current node name on the device: read on connection...",
    "z. B. Leo" to "e.g. Leo",
    "Gerätename '{0}' gesetzt." to "Device name '{0}' set.",
    "5. Admin-PIN ändern" to "5. Change admin PIN",
    "Neue PIN (4–12 Ziffern)" to "New PIN (4–12 digits)",
    "Neue PIN wiederholen" to "Repeat new PIN",
    "Die Admin-PIN muss aus 4 bis 12 Ziffern (0–9) bestehen." to "The admin PIN must consist of 4 to 12 digits (0–9).",
    "Die beiden eingegebenen PINs stimmen nicht überein. Bitte beide Felder identisch ausfüllen." to "The two PINs entered do not match. Please fill in both fields identically.",
    "Admin-PIN wurde geändert." to "Admin PIN changed.",
    "Die Admin-PIN konnte nicht gespeichert werden." to "The admin PIN could not be saved.",
    "PIN setzen" to "Set PIN",
    "6. Voreingestellte Schnelltexte (unten im Chat)" to "6. Preset quick replies (at the bottom of the chat)",
    "Diese Felder erscheinen direkt über dem Eingabefeld im Chat und können angepasst werden." to "These fields appear directly above the input field in the chat and can be customized.",
    "Feld 1" to "Field 1",
    "Feld 2" to "Field 2",
    "Feld 3" to "Field 3",
    "Feld 4" to "Field 4",
    "Schnelltexte gespeichert." to "Quick replies saved.",
    "Schnelltexte speichern" to "Save quick replies",
    "Standard-Schnelltexte wiederhergestellt." to "Default quick replies restored.",
    "Standard" to "Default",
    "App-Version: {0}" to "App version: {0}",
    "Roomserver: nicht angemeldet" to "Room server: not logged in",
    "Roomserver: kein Passwort gespeichert" to "Room server: no password saved",
    "Roomserver: Anmeldung läuft …" to "Room server: logging in …",
    "Roomserver: angemeldet" to "Room server: logged in",
    "Roomserver: Anmeldung fehlgeschlagen – {0}" to "Room server: login failed – {0}",
    "Roomserver: Anmeldung fehlgeschlagen" to "Room server: login failed",
    "Nicht mit dem Funkgerät verbunden" to "Not connected to the radio",
    "Kein Passwort gespeichert" to "No password saved",
    "Kontakte werden aktualisiert" to "Updating contacts",
    "Schlüssel des Roomservers unbekannt" to "Room server key unknown",
    "Keine Antwort vom Roomserver" to "No response from the room server",
    "Passwort falsch oder Zugang abgelehnt" to "Wrong password or access denied",
    "Name kopiert. Unten bei „Zusätzliche Alias-Namen“ den gewünschten Alias eintragen." to "Name copied. Enter the desired alias below under “Additional alias names”.",
    "Hallo!" to "Hello!",
    "PIN anzeigen" to "Show PIN",
    "PIN verbergen" to "Hide PIN",
    "7. Sendewiederholungen" to "7. Send retries",
    "Abstand zwischen den automatischen Wiederholungen einer nicht bestätigten Einzelnachricht (10–120 Sekunden). Kontakte: 3 Versuche, Roomserver: 6 Versuche." to "Interval between automatic retries of an unconfirmed direct message (10–120 seconds). Contacts: 3 attempts, room servers: 6 attempts.",
    "Abstand in Sekunden" to "Interval in seconds",
    "Bitte eine Zahl zwischen {0} und {1} eingeben." to "Please enter a number between {0} and {1}.",
    "Wiederholungsabstand gespeichert: {0} Sekunden." to "Retry interval saved: {0} seconds.",
    "Roomserver aktualisieren" to "Refresh room server",
    "Chatverlauf löschen ({0})" to "Delete chat history ({0})",
    "Chatverlauf löschen?" to "Delete chat history?",
    "Den gesamten Chatverlauf von „{0}“ ({1} Nachrichten) löschen? Das kann nicht rückgängig gemacht werden." to "Delete the entire chat history of “{0}” ({1} messages)? This cannot be undone.",
    "Chatverlauf von „{0}“ gelöscht." to "Chat history of “{0}” deleted.",
    "Seite {0} / {1}" to "Page {0} / {1}",
    "PSK im Gerät" to "PSK on device",
    "Offen / kein PSK" to "Open / no PSK",
    "Bin gut angekommen!" to "Arrived safely!",
    "Ich komme jetzt nach Hause" to "I'm coming home now",
    "Kannst du mich abholen?" to "Can you pick me up?",
    "Getrennt" to "Disconnected",
    "Bluetooth aus – warte..." to "Bluetooth off – waiting...",
    "Neue Nachrichten" to "New messages",
    "Benachrichtigungen bei neuen Chat-Nachrichten" to "Notifications for new chat messages",
    "Neue Nachricht" to "New message",
    "WLAN: IP-Adresse oder Hostname fehlt" to "Wi-Fi: IP address or hostname missing",
    "WLAN verbinde ({0}:{1})..." to "Wi-Fi connecting ({0}:{1})...",
    "WLAN verbunden ({0}:{1})" to "Wi-Fi connected ({0}:{1})",
    "WLAN getrennt – verbinde neu..." to "Wi-Fi disconnected – reconnecting...",
    "Verbinde automatisch neu..." to "Reconnecting automatically...",
    "Bluetooth-Berechtigung fehlt. Bitte einen Erwachsenen fragen." to "Bluetooth permission is missing. Please ask a grown-up.",
    "Erlauben" to "Allow",
    "Kein Bluetooth-Adapter gefunden" to "No Bluetooth adapter found",
    "Bitte Bluetooth einschalten" to "Please turn on Bluetooth",
    "Berechtigung 'Geräte in der Nähe' fehlt" to "'Nearby devices' permission missing",
    "BLE-Scanner nicht verfügbar" to "BLE scanner not available",
    "BLE-Scan durch Berechtigung blockiert" to "BLE scan blocked by permission",
    "BLE-Scan konnte nicht gestartet werden" to "BLE scan could not be started",
    "BLE-Scan Fehler ({0})" to "BLE scan error ({0})",
    "Verbinde..." to "Connecting...",
    "Suche Dienste..." to "Discovering services...",
    "Verbindung unterbrochen – stelle wieder her..." to "Connection interrupted – restoring...",
    "Bluetooth-Paketgröße zu klein, lange Nachrichten können fehlschlagen" to "Bluetooth packet size too small, long messages may fail",
    "Kopplung nicht abgeschlossen, bitte PIN am Funkgerät eingeben" to "Pairing not completed, please enter the PIN on the radio",
    "Verbunden" to "Connected",
    "Teilnehmer {0}" to "Participant {0}",
    "Kontakt {0}" to "Contact {0}",
    "Kanal {0}" to "Channel {0}",
    "Funkgerät wird vorbereitet..." to "Preparing radio...",
    "Funkgerät-Verbindung" to "Radio connection",
    "Hält die Verbindung zum MeshCore-Funkgerät im Hintergrund aktiv" to "Keeps the connection to the MeshCore radio active in the background",
    "Verbunden · {0}" to "Connected · {0}",
    "Sender" to "Sender",
    "MeshCore Gerät" to "MeshCore device",
    "Scope / Region: {0}" to "Scope / region: {0}",
    "9. Chat-Hintergrund & Lesbarkeit" to "9. Chat background & readability",
    "Kinder & Verspielt" to "Kids & Playful",
    "Senioren & Klar (Ruhig & Kontrastreich)" to "Seniors & Clear (Calm & High Contrast)",
    "Classic" to "Classic",
    "Standard" to "Default",
    "Doodle" to "Doodle",
    "Spiel & Spaß" to "Play & Fun",
    "Weltraum" to "Space",
    "Entdecker" to "Explorer",
    "Zauberwald" to "Magic Forest",
    "Fantasie" to "Fantasy",
    "Skater & Comic" to "Skater & Comic",
    "Cool & Bunt" to "Cool & Colorful",
    "Natur & Botanik" to "Nature & Botanic",
    "Warm & Ruhig" to "Warm & Calm",
    "Klassisch & Papier" to "Classic & Paper",
    "Buchseite / Kontrast" to "Book page / Contrast",
    "Klar & Kontrastreich" to "Clear & High Contrast",
    "Senioren-Modus Pur" to "Pure Senior Mode",
    "Kontakt-Avatar" to "Contact avatar",
    "Eigener Avatar" to "Own avatar",
    "Automatisch" to "Automatic",
    "Avatar '{0}' für Kontakt gespeichert." to "Avatar '{0}' saved for contact.",
    "Automatischer Avatar für Kontakt aktiviert." to "Automatic avatar enabled for contact.",
    "Avatar '{0}' für '{1}' gespeichert." to "Avatar '{0}' saved for '{1}'.",
    "Automatischer Avatar für '{0}' aktiviert." to "Automatic avatar enabled for '{0}'.",
    "Eigener Avatar auf '{0}' geändert." to "Own avatar changed to '{0}'.",
    "Gruppen-Symbol: {0}" to "Group icon: {0}",
    "Gruppen-Symbol '{0}' für Kanal {1} gespeichert." to "Group icon '{0}' saved for channel {1}.",
    "Junge (Mütze)" to "Boy (cap)",
    "Mädchen (Zöpfe)" to "Girl (pigtails)",
    "Kind (Locken)" to "Kid (curls)",
    "Teen (Cool)" to "Teen (cool)",
    "Mama / Frau" to "Mom / Woman",
    "Papa / Mann" to "Dad / Man",
    "Oma" to "Grandma",
    "Opa" to "Grandpa",
    "Fuchs" to "Fox",
    "Kätzchen" to "Kitten",
    "Hund" to "Dog",
    "Bär" to "Bear",
    "Hase" to "Bunny",
    "Eule" to "Owl",
    "Haus" to "House",
    "Stadt" to "City",
    "Zelt" to "Tent",
    "Berge" to "Mountains",
    "Lagerfeuer" to "Campfire",
)
