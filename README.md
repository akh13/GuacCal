# GuacCal
A calendaring and reservation system for Apache Guacamole.

GuacCal lets people reserve a connection for a block of time. While a
reservation is in force:

- the connection shows who it is reserved for, and until when, along
  with who is connected to it right now;
- anyone else who tries to connect is refused, and told who holds it;
- anyone else already connected is warned beforehand, gets a one-minute
  countdown, and is disconnected when the reservation starts.

It is an extension for Guacamole 1.6.0 using a PostgreSQL database.

Reservations are made on the home page, in a **Reservations** section
under the list of connections: click a system to open its calendar, drag
across free time to reserve it, drag or stretch your own reservations to
change them, and click one to see it, change its note or delete it.
A link in the same section gives each person the address of a calendar
feed of their own reservations, to subscribe to from a calendar
application.

## Installing

Build the extension and copy the `.jar` into the `extensions` folder of
`GUACAMOLE_HOME`, then restart Guacamole:

    ./mvnw package
    cp target/guaccal-0.1.0.jar /etc/guacamole/extensions/

A JDK (17 or newer) is needed to build. On first start GuacCal creates a
`guaccal_reservation` and `guaccal_feed` tables in Guacamole's database,
and the `btree_gist` PostgreSQL extension if it is not already there.

## Settings

All optional, in `guacamole.properties`:

| Setting | Default | Meaning |
|---|---|---|
| `guaccal-enforce` | `true` | Refuse other people while a reservation is in force. When `false`, reservations are only displayed. |
| `guaccal-kick` | `true` | Disconnect other people already connected when a reservation starts. |
| `guaccal-warning-minutes` | `30` | How long before a reservation the people connected are warned. `0` turns warnings off. |
| `guaccal-admins-exempt` | `true` | Spare Guacamole administrators from refusal and disconnection. |
| `guaccal-max-hours` | `0` | Longest a single reservation may be, in hours. `0` means no limit. Administrators are not limited. |
| `guaccal-max-days-ahead` | `0` | How many days ahead a reservation may start. `0` means no limit. Administrators are not limited. |
| `guaccal-test-reservations` | none | A fixed list of reservations to use instead of the database, for testing: `connection-id,username,start,end` entries separated by `;`, with ISO-8601 timestamps. |

Disconnecting someone ends their Guacamole session only. Whatever they
left running on the remote system keeps running.

## Web API

For a signed-in user, under `api/session/ext/{data source}/guaccal/`
(the data source is normally `postgresql`):

| Request | Does |
|---|---|
| `GET reservations?connection=&from=&to=` | Lists reservations, for one connection or for all the user can see. |
| `POST reservations` | Creates one from `{connection, start, end, note}`. |
| `PUT reservations/{id}` | Changes `start`, `end` or `note`. |
| `DELETE reservations/{id}` | Removes one. |

| `GET feed` | Returns the token of the user's own calendar feed. |
| `POST feed` | Replaces that token; the old feed address stops working. |

The feed itself is public at `api/ext/guaccal/feed/{token}.ics`, because
calendar services fetch feeds without signing in. The token is long and
random, and the feed contains only that one person's reservations.

People can change their own reservations; administrators can change
anyone's and can create them for other people by adding `username`.
Overlapping reservations for a connection are refused.

## Trying it out

`dev/run.sh up` starts a throwaway Guacamole in Docker with the extension
installed, and `dev/seed.py` adds test users and connections to it. See
the comments at the top of each.

## Third-party software

The calendar is drawn by [FullCalendar](https://fullcalendar.io/) (MIT
licence), bundled as `src/main/resources/js/fullcalendar.min.js`.
