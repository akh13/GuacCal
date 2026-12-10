/**
 * GuacCal client side: tells people about reservations while they are
 * connected, or trying to connect, using Guacamole's own status dialog.
 *
 * The <guaccal-watch> element is patched into Guacamole's client status
 * dialog (see html/client-watch.html), which gives it the open client and
 * the status that dialog is showing. With those it does three things:
 *
 *   - warns when the connection is about to be reserved for someone else,
 *   - counts down the last minute before the session is ended, and
 *   - replaces Guacamole's generic "in use" and "disconnected" messages
 *     with one naming who the system is reserved for.
 *
 * Everything it knows comes from the "guaccal-*" attributes the server
 * side computes for each connection.
 */
angular.module('guacCal', []);
angular.module('index').requires.push('guacCal');

angular.module('guacCal').directive('guaccalWatch', ['$injector', function guaccalWatch($injector) {

    const $filter               = $injector.get('$filter');
    const $interval             = $injector.get('$interval');
    const $q                    = $injector.get('$q');
    const $timeout              = $injector.get('$timeout');
    const authenticationService = $injector.get('authenticationService');
    const ClientIdentifier      = $injector.get('ClientIdentifier');
    const ManagedClientState    = $injector.get('ManagedClientState');

    /** How often the connection's reservations are re-read, in milliseconds. */
    const POLL_INTERVAL = 30000;

    /** Length of the final countdown before a session is ended, in seconds. */
    const FINAL_COUNTDOWN = 60;

    /** Stock messages that may really mean "this system is reserved". */
    const REFUSED_KEYS = [ 'CLIENT.ERROR_TUNNEL_205', 'CLIENT.ERROR_CLIENT_205' ];
    const DISCONNECTED_KEY = 'CLIENT.TEXT_CLIENT_STATUS_DISCONNECTED';

    const formatTime = function formatTime(iso) {
        return $filter('date')(new Date(iso), 'MMM d, h:mm a');
    };

    return {
        restrict : 'E',
        scope    : { client : '=', status : '=' },
        link     : function linkWatch(scope) {

            /** yield-at values already warned about, so each warns once. */
            let warnedFor = null;
            let countedDownFor = null;
            let finalTimer = null;

            /**
             * Reads the connection's reservation attributes fresh from the
             * server (connectionService would answer from its cache).
             */
            const fetchReservation = function fetchReservation() {

                if (!scope.client)
                    return $q.reject();

                const id = ClientIdentifier.fromString(scope.client.id);
                if (id.type !== ClientIdentifier.Types.CONNECTION)
                    return $q.reject();

                return authenticationService.request({
                    method : 'GET',
                    url    : 'api/session/data/' + encodeURIComponent(id.dataSource)
                           + '/connections/' + encodeURIComponent(id.id)
                }).then(function parse(connection) {

                    const attributes = connection.attributes || {};
                    const me = (authenticationService.getCurrentUsername() || '').toLowerCase();
                    const reservedBy = attributes['guaccal-reserved-by'];

                    return {
                        reservedByOther : attributes['guaccal-reserved-now'] === 'true'
                                && !!reservedBy && reservedBy.toLowerCase() !== me,
                        reservedBy    : reservedBy,
                        reservedUntil : attributes['guaccal-reserved-until'],
                        yieldTo    : attributes['guaccal-yield-to'],
                        yieldAt    : attributes['guaccal-yield-at'],
                        yieldUntil : attributes['guaccal-yield-until'],
                        warning    : attributes['guaccal-yield-warning'] === 'true',
                        kick       : attributes['guaccal-yield-kick'] === 'true',

                        // Measured against the server's clock, not this one
                        deadline   : Date.now() + 1000 * parseInt(attributes['guaccal-yield-in'] || '0')
                    };

                });

            };

            const isConnected = function isConnected() {
                return !!scope.client && scope.client.clientState.connectionState
                        === ManagedClientState.ConnectionState.CONNECTED;
            };

            /** Our dialogs never replace one of Guacamole's own. */
            const canShow = function canShow() {
                return isConnected() && (!scope.status || scope.status.guaccal);
            };

            const ACKNOWLEDGE = {
                name     : 'GUACCAL.ACTION_ACKNOWLEDGE',
                callback : function acknowledge() { scope.status = false; }
            };

            const showFinalCountdown = function showFinalCountdown(reservation, remaining) {
                countedDownFor = warnedFor = reservation.yieldAt;
                scope.status = {
                    guaccal   : true,
                    className : 'error',
                    title     : 'GUACCAL.DIALOG_HEADER_RESERVED',
                    text      : {
                        key       : 'GUACCAL.TEXT_FINAL',
                        variables : { USER : reservation.yieldTo, AT : formatTime(reservation.yieldAt) }
                    },
                    countdown : { text : 'GUACCAL.TEXT_COUNTDOWN', remaining : remaining },
                    actions   : [ ACKNOWLEDGE ]
                };
            };

            const showWarning = function showWarning(reservation, remaining) {
                warnedFor = reservation.yieldAt;
                scope.status = {
                    guaccal   : true,
                    className : 'guaccal-warning',
                    title     : 'GUACCAL.DIALOG_HEADER_UPCOMING',
                    text    : {
                        key       : remaining <= 0 ? 'GUACCAL.TEXT_WARNING_ACTIVE'
                                  : reservation.kick ? 'GUACCAL.TEXT_WARNING_KICK'
                                  : 'GUACCAL.TEXT_WARNING',
                        variables : {
                            USER  : reservation.yieldTo,
                            AT    : formatTime(reservation.yieldAt),
                            UNTIL : formatTime(reservation.yieldUntil)
                        }
                    },
                    actions : [ ACKNOWLEDGE ]
                };
            };

            /** Shows whichever dialog the reservation calls for right now. */
            const act = function act(reservation) {

                $timeout.cancel(finalTimer);

                if (!reservation.yieldTo || !canShow())
                    return;

                const remaining = Math.round((reservation.deadline - Date.now()) / 1000);

                if (reservation.kick && remaining > 0 && remaining <= FINAL_COUNTDOWN) {
                    if (countedDownFor !== reservation.yieldAt)
                        showFinalCountdown(reservation, remaining);
                    return;
                }

                if (reservation.warning && warnedFor !== reservation.yieldAt)
                    showWarning(reservation, remaining);

                // Come back exactly when the final countdown is due
                if (reservation.kick && remaining > FINAL_COUNTDOWN)
                    finalTimer = $timeout(function finalCountdownDue() {
                        act(reservation);
                    }, (remaining - FINAL_COUNTDOWN) * 1000);

            };

            const poll = function poll() {
                if (isConnected())
                    fetchReservation().then(act, angular.noop);
            };

            const polling = $interval(poll, POLL_INTERVAL);
            scope.$watch('client.clientState.connectionState', poll);

            // Name the reservation when Guacamole reports a refusal or a
            // disconnection that the reservation caused
            scope.$watch('status', function statusChanged(status) {

                if (!status || status.guaccal || !status.text)
                    return;

                const refused = REFUSED_KEYS.indexOf(status.text.key) !== -1;
                const disconnected = status.text.key === DISCONNECTED_KEY;
                if (!refused && !disconnected)
                    return;

                fetchReservation().then(function explain(reservation) {

                    if (scope.status !== status || !reservation.reservedByOther)
                        return;

                    // A disconnection is only ours if sessions get ended
                    if (disconnected && !reservation.kick)
                        return;

                    status.guaccal = true;
                    status.className = 'error';
                    status.title = 'GUACCAL.DIALOG_HEADER_RESERVED';
                    status.text = {
                        key       : disconnected ? 'GUACCAL.TEXT_SESSION_ENDED' : 'GUACCAL.TEXT_RESERVED_NOW',
                        variables : {
                            USER  : reservation.reservedBy,
                            UNTIL : formatTime(reservation.reservedUntil)
                        }
                    };

                }, angular.noop);

            });

            scope.$on('$destroy', function cleanUp() {
                $interval.cancel(polling);
                $timeout.cancel(finalTimer);
            });

        }
    };

}]);

/**
 * Keeps one connection's "guaccal-*" attributes current on the home page:
 * straight after its reservations change, and once a minute so that
 * reservations start and end, and people come and go, without a reload.
 */
angular.module('guacCal').directive('guaccalSync', ['$injector', function guaccalSync($injector) {

    const $interval             = $injector.get('$interval');
    const $rootScope            = $injector.get('$rootScope');
    const authenticationService = $injector.get('authenticationService');

    /** How often each connection is re-read, in milliseconds. */
    const SYNC_INTERVAL = 60000;

    return {
        restrict : 'E',
        scope    : { item : '=' },
        link     : function linkSync(scope) {

            const refresh = function refresh() {

                const item = scope.item;
                if (!item || !item.wrappedItem)
                    return;

                authenticationService.request({
                    method : 'GET',
                    url    : 'api/session/data/' + encodeURIComponent(item.dataSource)
                           + '/connections/' + encodeURIComponent(item.identifier)
                }).then(function refreshed(connection) {

                    const current = item.wrappedItem.attributes || (item.wrappedItem.attributes = {});
                    const fresh = connection.attributes || {};

                    Object.keys(current).forEach(function drop(name) {
                        if (name.indexOf('guaccal-') === 0)
                            delete current[name];
                    });

                    Object.keys(fresh).forEach(function copy(name) {
                        if (name.indexOf('guaccal-') === 0)
                            current[name] = fresh[name];
                    });

                }, angular.noop);

            };

            const polling = $interval(refresh, SYNC_INTERVAL);

            const stopListening = $rootScope.$on('guaccalChanged', function changed(event, change) {
                if (scope.item && change.dataSource === scope.item.dataSource
                        && String(change.connection) === String(scope.item.identifier))
                    refresh();
            });

            scope.$on('$destroy', function cleanUp() {
                $interval.cancel(polling);
                stopListening();
            });

        }
    };

}]);

/**
 * The calendar of one connection: a week of its reservations, where
 * dragging across empty time makes a reservation, dragging or stretching
 * one of your own changes it, and clicking one shows it, with its note
 * and a way to delete it if it is yours.
 */
angular.module('guacCal').directive('guaccalCalendar', ['$injector', function guaccalCalendar($injector) {

    const $filter               = $injector.get('$filter');
    const $rootScope            = $injector.get('$rootScope');
    const $timeout              = $injector.get('$timeout');
    const authenticationService = $injector.get('authenticationService');
    const guacNotification      = $injector.get('guacNotification');

    const formatTime = function formatTime(date) {
        return $filter('date')(date, 'MMM d, h:mm a');
    };

    const closeDialog = function closeDialog() {
        guacNotification.showStatus(false);
    };

    const CLOSE = { name : 'GUACCAL.ACTION_CLOSE', callback : closeDialog };

    /** The single text field of the reservation dialogs. */
    const NOTE_FORM = [ { name : 'note', type : 'TEXT' } ];

    /** Shows why the server refused something. */
    const showError = function showError(error) {
        guacNotification.showStatus({
            className : 'error',
            title     : 'APP.DIALOG_HEADER_ERROR',
            text      : (error && error.translatableMessage) || { key : 'GUACCAL.ERROR_UNKNOWN' },
            actions   : [ CLOSE ]
        });
    };

    return {
        restrict : 'E',
        scope    : { datasource : '=', connection : '=', name : '=' },
        template : '<div class="guaccal-calendar"></div>',
        link     : function linkCalendar(scope, element) {

            const url = 'api/session/ext/' + encodeURIComponent(scope.datasource)
                      + '/guaccal/reservations';

            let calendar = null;

            /** Redraws the calendar and tells the rest of the page. */
            const changed = function changed() {
                if (calendar)
                    calendar.refetchEvents();
                $rootScope.$broadcast('guaccalChanged', {
                    dataSource : scope.datasource,
                    connection : scope.connection
                });
            };

            const toEvent = function toEvent(reservation) {
                return {
                    id       : String(reservation.id),
                    title    : reservation.username + (reservation.note ? ' – ' + reservation.note : ''),
                    start    : reservation.start,
                    end      : reservation.end,
                    editable : reservation.editable,
                    classNames    : [ reservation.mine ? 'guaccal-mine' : 'guaccal-other' ],
                    extendedProps : { reservation : reservation }
                };
            };

            const load = function load(range, success, failure) {
                authenticationService.request({
                    method : 'GET',
                    url    : url,
                    params : {
                        connection : scope.connection,
                        from       : range.start.toISOString(),
                        to         : range.end.toISOString()
                    }
                }).then(function loaded(reservations) {
                    success(reservations.map(toEvent));
                }, function loadFailed(error) {
                    failure(error);
                    showError(error);
                });
            };

            /** Asks what a dragged-out block of time is for, then reserves it. */
            const create = function create(selection) {

                const model = { note : '' };

                const reserve = function reserve() {
                    closeDialog();
                    calendar.unselect();
                    authenticationService.request({
                        method : 'POST',
                        url    : url,
                        data   : {
                            connection : scope.connection,
                            start      : selection.start.toISOString(),
                            end        : selection.end.toISOString(),
                            note       : model.note
                        }
                    }).then(changed, showError);
                };

                const cancel = function cancel() {
                    closeDialog();
                    calendar.unselect();
                };

                scope.$evalAsync(function askForNote() {
                    guacNotification.showStatus({
                        title : 'GUACCAL.DIALOG_HEADER_NEW_RESERVATION',
                        text  : {
                            key       : 'GUACCAL.TEXT_CONFIRM_RESERVE',
                            variables : {
                                NAME  : scope.name,
                                FROM  : formatTime(selection.start),
                                UNTIL : formatTime(selection.end)
                            }
                        },
                        forms         : NOTE_FORM,
                        formNamespace : 'GUACCAL',
                        formModel     : model,
                        actions       : [
                            { name : 'GUACCAL.ACTION_RESERVE', callback : reserve },
                            { name : 'GUACCAL.ACTION_CANCEL',  callback : cancel }
                        ]
                    });
                });

            };

            /** Saves a reservation that was dragged or stretched. */
            const move = function move(change) {
                authenticationService.request({
                    method : 'PUT',
                    url    : url + '/' + encodeURIComponent(change.event.id),
                    data   : {
                        start : change.event.start.toISOString(),
                        end   : change.event.end.toISOString()
                    }
                }).then(changed, function moveFailed(error) {
                    change.revert();
                    showError(error);
                });
            };

            /** Shows one reservation; its holder can change the note or delete it. */
            const inspect = function inspect(click) {

                const reservation = click.event.extendedProps.reservation;
                const model = { note : reservation.note || '' };

                const status = {
                    title : 'GUACCAL.DIALOG_HEADER_RESERVATION',
                    text  : {
                        key       : reservation.note && !reservation.editable
                                  ? 'GUACCAL.TEXT_RESERVATION_NOTE' : 'GUACCAL.TEXT_RESERVATION',
                        variables : {
                            USER  : reservation.username,
                            FROM  : formatTime(click.event.start),
                            UNTIL : formatTime(click.event.end),
                            NOTE  : reservation.note
                        }
                    },
                    actions : [ CLOSE ]
                };

                if (reservation.editable) {

                    status.forms = NOTE_FORM;
                    status.formNamespace = 'GUACCAL';
                    status.formModel = model;

                    status.actions = [
                        {
                            name     : 'GUACCAL.ACTION_SAVE_NOTE',
                            callback : function saveNote() {
                                closeDialog();
                                authenticationService.request({
                                    method : 'PUT',
                                    url    : url + '/' + encodeURIComponent(reservation.id),
                                    data   : { note : model.note }
                                }).then(changed, showError);
                            }
                        },
                        {
                            name      : 'GUACCAL.ACTION_DELETE',
                            className : 'danger',
                            callback  : function deleteReservation() {
                                closeDialog();
                                authenticationService.request({
                                    method : 'DELETE',
                                    url    : url + '/' + encodeURIComponent(reservation.id)
                                }).then(changed, showError);
                            }
                        },
                        CLOSE
                    ];

                }

                scope.$evalAsync(function showReservation() {
                    guacNotification.showStatus(status);
                });

            };

            const notInThePast = function notInThePast(span) {
                return span.end > new Date();
            };

            // Wait until the element is on the page, or the calendar
            // cannot measure itself
            $timeout(function renderCalendar() {

                const start = new Date();
                start.setHours(Math.max(0, start.getHours() - 2), 0, 0, 0);

                calendar = new FullCalendar.Calendar(element[0].firstChild, {
                    initialView   : 'timeGridWeek',
                    headerToolbar : { left : 'prev,next today', center : 'title', right : 'timeGridWeek,timeGridDay' },
                    height        : 560,
                    allDaySlot    : false,
                    nowIndicator  : true,
                    scrollTime    : start.toTimeString().slice(0, 8),
                    slotDuration  : '00:30:00',
                    firstDay      : 1,
                    selectable    : true,
                    selectMirror  : true,
                    selectOverlap : false,
                    eventOverlap  : false,

                    // The selection has to survive the click on "Reserve"
                    unselectAuto  : false,

                    selectAllow   : notInThePast,
                    eventAllow    : notInThePast,
                    events        : load,
                    select        : create,
                    eventDrop     : move,
                    eventResize   : move,
                    eventClick    : inspect
                });

                calendar.render();

            });

            scope.$on('$destroy', function destroyCalendar() {
                if (calendar)
                    calendar.destroy();
            });

        }
    };

}]);

/**
 * A link that shows the signed-in person the address of their own
 * calendar feed, for subscribing to from a calendar application.
 */
angular.module('guacCal').directive('guaccalFeedLink', ['$injector', function guaccalFeedLink($injector) {

    const $q                    = $injector.get('$q');
    const $window               = $injector.get('$window');
    const authenticationService = $injector.get('authenticationService');
    const guacNotification      = $injector.get('guacNotification');

    const CLOSE = {
        name     : 'GUACCAL.ACTION_CLOSE',
        callback : function close() { guacNotification.showStatus(false); }
    };

    const showError = function showError(error) {
        guacNotification.showStatus({
            className : 'error',
            title     : 'APP.DIALOG_HEADER_ERROR',
            text      : (error && error.translatableMessage) || { key : 'GUACCAL.ERROR_UNKNOWN' },
            actions   : [ CLOSE ]
        });
    };

    return {
        restrict : 'E',
        scope    : { datasources : '=' },
        template : '<a class="guaccal-feed-link" ng-click="open()">{{\'GUACCAL.ACTION_SUBSCRIBE\' | translate}}</a>',
        link     : function linkFeed(scope) {

            /**
             * Asks each data source in turn for the feed token; the feed
             * is the same whichever one answers.
             */
            const requestToken = function requestToken(method) {
                const sources = Object.keys(scope.datasources || {});
                return sources.reduce(function tryNext(attempt, source) {
                    return attempt.catch(function tryThisSource() {
                        return authenticationService.request({
                            method : method,
                            url    : 'api/session/ext/' + encodeURIComponent(source) + '/guaccal/feed'
                        });
                    });
                }, $q.reject());
            };

            const show = function show(feed, copied) {

                const address = new URL('api/ext/guaccal/feed/' + feed.token + '.ics',
                        $window.document.baseURI).href;

                guacNotification.showStatus({
                    title   : 'GUACCAL.DIALOG_HEADER_FEED',
                    text    : {
                        key       : copied ? 'GUACCAL.TEXT_FEED_COPIED' : 'GUACCAL.TEXT_FEED',
                        variables : { URL : address }
                    },
                    actions : [
                        {
                            name     : 'GUACCAL.ACTION_COPY_LINK',
                            callback : function copyLink() {
                                $q.when($window.navigator.clipboard.writeText(address))
                                    .then(function linkCopied() { show(feed, true); }, angular.noop);
                            }
                        },
                        {
                            name     : 'GUACCAL.ACTION_NEW_LINK',
                            callback : function replaceLink() {
                                requestToken('POST').then(show, showError);
                            }
                        },
                        CLOSE
                    ]
                });

            };

            scope.open = function open() {
                requestToken('GET').then(show, showError);
            };

        }
    };

}]);

/**
 * Says which time zone the reservation times on this page are shown in:
 * the one the viewer's own computer is set to.
 */
angular.module('guacCal').directive('guaccalTimezone', [function guaccalTimezone() {

    /**
     * Describes the browser's time zone, such as
     * "Europe/London (UTC+01:00)".
     *
     * @returns {string}
     *     The zone's name, where the browser knows it, and its current
     *     offset from UTC.
     */
    const describeZone = function describeZone() {

        const minutes = -new Date().getTimezoneOffset();
        const size = Math.abs(minutes);
        const pad = function pad(value) { return (value < 10 ? '0' : '') + value; };
        const offset = 'UTC' + (minutes < 0 ? '-' : '+')
                + pad(Math.floor(size / 60)) + ':' + pad(size % 60);

        let name = null;
        try {
            name = Intl.DateTimeFormat().resolvedOptions().timeZone;
        }
        catch (ignored) {
            // Older browsers: the offset alone still answers the question
        }

        return name ? name.replace(/_/g, ' ') + ' (' + offset + ')' : offset;

    };

    return {
        restrict : 'E',
        scope    : {},
        template : '<span class="guaccal-timezone" translate="GUACCAL.TEXT_TIMEZONE"'
                 + ' translate-values="{ ZONE : zone }"></span>',
        link     : function linkTimezone($scope) {
            $scope.zone = describeZone();
        }
    };

}]);
