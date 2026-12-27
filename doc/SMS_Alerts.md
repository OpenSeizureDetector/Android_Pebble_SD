# SMS alerts

## Message formats

| Message | Content |
|---|---|
| Alarm | `<SMSMsg> HH:mm 1651f3` |
| False alarm | `<SMSFalseAlarmMsg> HH:mm 1651f3` |
| Location | `Loc: https://maps.google.com/?q=lat,lon 1651f3` |

The texts are built in `SmsText.java`.

## Do not remove `1651f3`

The [SMS Annunciator](https://github.com/OpenSeizureDetector/SMSAnnunciator) app on a carer's
phone sounds an alarm only if an SMS contains `1651f3` (the last six characters of the OSD UUID).
Without it, an alert looks like an ordinary text message. Every alert SMS must contain it.

## Each message must fit in one SMS

The Annunciator only checks the first part of a message, and `sendTextMessage()` may fail for
text longer than one SMS. One SMS holds:

- 160 characters of the GSM alphabet (some, such as `€`, count as two), or
- 70 UCS-2 units if the text contains any other character (such as `ê` or emoji).

After the time and code, this leaves 147 (GSM) or 57 (UCS-2) for the user's text.
The settings screen enforces this, and `SmsText` also shortens older, longer saved texts.

The location SMS has no user text: the link and code alone need up to 59 characters.
Keep `https://` so that the link can be tapped.

## Testing

On real phones, with both plain and non-GSM text, check that each message arrives as one SMS,
triggers the Annunciator, and that the map link opens.
