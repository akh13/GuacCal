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
                    guaccal : true,
                    title   : 'GUACCAL.DIALOG_HEADER_UPCOMING',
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
