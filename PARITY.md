# Parity with the official Telegram watch apps

Sources: Telegram blog "Smartwatch Apps…" (2026-06-11), 9to5Google and Android Authority (Wear OS), 9to5Mac and GSMArena (Apple Watch). The articles are short announcements, so the list below is what is publicly documented, not a full spec. Re-check on a real official app before building each item.

Status: ✅ have · 🟡 partial · ❌ missing

| Official feature | Apple Watch | Wear OS | WearTG |
|---|---|---|---|
| Login by QR from the phone + cloud password | ✅ | ? | ✅ (QR, phone code, 2FA) |
| Browse chats | ✅ | ✅ | ✅ |
| Contacts list | ✅ | ? | ✅ (menu → Contacts) |
| Chat folders | ? | ? | ✅ folder tabs on the chat list + archive |
| Read messages of any length | ✅ | ✅ | ✅ |
| Send text | ✅ | ✅ | ✅ (Enter sends since 0.3.1) |
| Send voice message | ✅ | ✅ | ✅ (60 s cap) |
| Listen to voice messages | ✅ | ✅ | ✅ |
| Reply by text / voice | ✅ | ✅ | ✅ (Reply, Voice reply) |
| View photos | ✅ | ✅ | ✅ (zoom, rotary) |
| View videos | ✅ | ✅ | ✅ |
| View video messages (round) | ✅ | ✅ | ✅ |
| GIF playback | ✅ | ? | 🟡 handled as media, not autoplay in chat |
| Preview locations | ✅ | disputed | ✅ map preview in chat + location screen |
| Send location | ✅ (GSMArena) | ? | ✅ (+ → Location, needs location permission) |
| Send stickers | ✅ | disputed | ✅ grid with tabs (0.3.1) |
| Mute chat | ? | ✅ | ✅ 1 hour, 8 hours, 2 days, forever |
| Pin chat | ? | ✅ | ✅ |
| Delete messages | ? | ✅ | ✅ |
| Delete / leave a chat | ? | "delete threads" | ✅ |
| Incoming-message notifications with reply | ? | ? | ✅ opt-in (menu → Notifications); foreground service, no push |

## WearTG extras to keep (render natively)
Media viewer for every media type, profile pictures, polls, reactions, forwarding, edit, message search, pinned messages, archive, quick replies, signed self-updates.

## Not done in 1.0
- GIFs open in the media viewer; they do not autoplay inside the chat bubble.
- Screens were not rebuilt to mirror the official layouts pixel for pixel; the official apps are only documented in short announcements. The sticker picker, composer and chat actions follow the official behaviour.

## Build order
1. Notifications with inline reply; contacts; folders; mute durations; delete/leave chat.
2. Location view + send; voice reply; GIF autoplay.
3. Menu redesign to the official layout (chat list, chat screen, composer) once the feature set is in.
