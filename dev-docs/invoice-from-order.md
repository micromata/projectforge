# Rechnung aus dem Auftrag anlegen

**Status:** Umgesetzt (Schritt 4, Variante 1 aus [finance-requests.md](finance-requests.md)). Offen: Button je
Zahlplanposition, Einheit und Tages-/Stundensatz (Finance, Punkt 2), Debitor am Auftrag, Rücksprung zum Auftrag nach dem
Speichern.

## Ablauf

Im Auftrag gibt es „Rechnung anlegen“ für den ganzen Auftrag (Cross-Link im Kopf) und je offener Position (Link in der
Position, `edit/create-invoice-link.tsx`). Beide öffnen `/invoice/new?order=<id>[&orderPosition=<posId>][&template=<nr>|none]`:
eine neue, ungespeicherte Rechnung, die das Backend vorbelegt (`OutgoingInvoiceEntityRest.newBaseDTO`). Die URL übersteht
einen Reload und ist teilbar (`edit.newEntryParams` der Rechnungsseite).

Angeboten wird es nur mit `Auftrag.invoiceInsertAccess` (Insert-Recht für Rechnungen und Zugriff auf die einzelne
Rechnung, `OutgoingInvoiceEntityRest.hasInvoiceInsertAccess`). Der Server prüft das in `newEntry` selbst noch einmal
(`checkLoggedInUserInsertAccess`, `checkSingleInvoiceDetailAccess`, Lesezugriff über `AuftragDao.find`).

## Vorbelegung

- Kunde, Projekt, Betreff (Titel des Auftrags), Leistungszeitraum des Auftrags (bei einer Position mit eigenem
  Zeitraum dieser).
- Bestellnummer (BT-13): die der Position, sonst die des Auftrags. Haben die Positionen eines Gesamtauftrags
  unterschiedliche Nummern, wird abgelehnt (406, `fibu.auftrag.createInvoice.error.differentOrderNumbers`); die Rechnungen
  werden dann je Position angelegt. Kostenstelle (BT-19) mit demselben Vorrang, ohne Ablehnung. Ansprechpartner (BT-56/58)
  aus dem Auftrag.
- Positionen (`buildInvoicePositionsFromOrder`, Companion, ohne Spring getestet):
  - Kandidaten: nicht gelöscht, nicht vollständig fakturiert, nicht abgelehnt/ersetzt.
  - Betrag: Summe der erreichten, noch nicht fakturierten Zahlplanraten der Position, deren Bemerkungen unter dem Titel
    der Position im Text; sonst der noch nicht fakturierte Rest. Nicht erreichte Raten entfallen.
  - Gesamtauftrag: Positionen mit Betrag 0 entfallen; bleibt keine, kommen alle Kandidaten ohne Betrag. Alte Raten ohne
    Position werden eigene, unverknüpfte Positionen.
  - Menge 1, Standard-USt (`FIBU_DEFAULT_VAT`), Verknüpfung zur Auftragsposition, Leistungszeitraum nur bei eigenem.
- Vorlage (Finance, Punkte 4 und 5): Zahlungsziel und Skonto in Tagen, Konto (Debitor) und Kostenzuweisungen kommen aus
  einer früheren Rechnung (`applyInvoiceTemplate`). Vorgeschlagen wird die neueste Rechnung (Typ Rechnung) des Projekts
  und Kunden, deren Kost2 alle zum Projekt des Auftrags gehören (`RechnungDao.selectLatestIdsOfProjekt`). Die Maske
  nennt sie (`InvoiceTemplateNotice`); eine andere lässt sich per Rechnungsnummer wählen, oder keine (`template=none`).
  Die Maske prüft die Nummer vorher (`templateCheck`, dieselbe Prüfung wie `newEntry`): Passt sie nicht, meldet ein
  Dialog den Grund, Formular und URL bleiben; nur ein direkter Link mit unpassender Vorlage bekommt die 406. Kostenzuweisungen: die Anteile der Vorlagenposition zur selben Auftragsposition, sonst das
  eine Kost1/Kost2-Paar der Vorlage mit dem ganzen Betrag, sonst keine; auf den neuen Betrag skaliert. Ohne Projekt am
  Auftrag keine Kostenzuweisungen. Ein Auftrag ohne Kunde und ohne Projekt (nur Freitext-Kunde) nimmt keine Vorlage an:
  Nichts sagt dann, ob deren Konto (Debitor) passt (`templateMatchesOrder`). Der Wechsel der Vorlage fragt vorher, wenn
  in der Rechnung schon etwas eingegeben ist.
- Danach die leeren E-Rechnungsfelder aus dem Konto (`fillEInvoiceFieldsFromAccount`), wie beim Klonen.

## Fehler

Was sich nicht vorbelegen lässt (fremde oder abgeschlossene Position, nichts zu fakturieren, unpassende Vorlage), wirft
`NewEntryPresetException`; `AbstractEntityRest.getNewEntry` antwortet mit 406 und der Meldung, die die Seite statt des
Formulars zeigt (`fetchNew`, `entity-edit-body.tsx`).

## Tests

- `InvoiceFromOrderTest`: Positionen, Bestellnummer, Vorlage (ohne Spring).
- `InvoiceFromOrderAccessTest`: `TEST_USER` abgewiesen und ohne Flag, Finance bekommt die Vorbelegung mit Vorlage; 406-Fälle.
- e2e `invoice-from-order.spec.ts`: ganzer Auftrag und Position im Browser, 406-Meldung, `normalo-user` abgewiesen.

## Entscheidungen von Finance

1. **Positionstext:** Titel der Auftragsposition. Bei einer Zahlplanrate kommen Position und Bemerkung der Rate in den Text.
2. **Einheit:** Bei der Menge ist eine Einheit wählbar (Stunden, Tage, Stück). Im Auftragsbuch kommt ein Tagessatz bzw.
   Stundensatz dazu, aus dem sich der Betrag berechnet. *(offen)*
3. **Betreff:** Titel des Auftrags.
4. **Zahlungsziel:** In den Stammdaten des Kontos hinterlegt (z. B. 90 Tage); die Rechnung übernimmt es von dort.
   *(umgesetzt über die Vorlage)*
5. **Kostenzuweisungen:** werden vorbelegt. *(über die Vorlage)*
6. **Bestellnummer:** Die Nummer der Position hat Vorrang. Fehlt sie, gilt die aus dem Reiter Rechnungsdaten des Auftrags.
7. **Zahlplan:** Die Position ist Pflichtfeld; es gilt die Bestellnummer der Position.
8. **Raten ohne Position** gibt es nicht, Raten und Positionen mischen sich also nicht.

### Debitor

Das DATEV-Konto ist der Debitor, die Firma, die zahlt. Er kann vom Kunden abweichen (Konzern als Kunde, Rechnungen an
Töchter) und lässt sich daher nicht aus dem Kunden ableiten. Nur Finance hat Zugriff auf die Konten: Die Vorbelegung setzt
das Konto nur, wenn es eindeutig feststeht (hier: aus der Vorlage); ein Auswahlfeld dafür bekommen nur Nutzer mit
Konto-Recht.
