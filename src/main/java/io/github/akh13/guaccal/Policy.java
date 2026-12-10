package io.github.akh13.guaccal;

import java.time.Duration;

/**
 * What a reservation is allowed to do to other people.
 *
 * @param enforce      whether others are refused while a reservation is in force
 * @param kick         whether others already connected are disconnected when
 *                     a reservation starts (only applies when enforcing)
 * @param warning      how long before a reservation others are warned;
 *                     zero means no warnings
 * @param adminsExempt whether administrators are spared refusal and disconnection
 */
public record Policy(boolean enforce, boolean kick, Duration warning, boolean adminsExempt) {

    /** Whether a user is refused connections reserved for someone else. */
    public boolean refuses(boolean administrator) {
        return enforce && !(administrator && adminsExempt);
    }

    /** Whether a user's session is ended when someone else's reservation starts. */
    public boolean disconnects(boolean administrator) {
        return kick && refuses(administrator);
    }

}
