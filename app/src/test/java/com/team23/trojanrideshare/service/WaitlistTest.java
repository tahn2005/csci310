package com.team23.trojanrideshare.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.team23.trojanrideshare.domain.ActivityStatus;
import com.team23.trojanrideshare.domain.CapacityStatus;
import com.team23.trojanrideshare.domain.ErrorCode;
import com.team23.trojanrideshare.domain.JoinRequest;
import com.team23.trojanrideshare.domain.RequestStatus;
import com.team23.trojanrideshare.domain.Ride;
import com.team23.trojanrideshare.testutil.Fixtures;
import com.team23.trojanrideshare.testutil.Results;

import org.junit.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/** Waitlist: joining a Full ride's waitlist, leaving it, and moving up when a seat opens. */
public class WaitlistTest extends ServiceTestBase {

    /** Alice organizes; departs in 2 days so riders can still leave (3-hour rule). */
    private Ride ride(int max, String... riders) {
        return db.put(Fixtures.ride("alice", Fixtures.USC, Fixtures.LAX, NOW.plusDays(2), max, riders));
    }

    private Results<Ride> join(String uid, Ride r) {
        as(uid);
        Results<Ride> res = new Results<>();
        joins.joinWaitlist(r.getRideId(), res);
        return res;
    }

    private Ride fresh(Ride r) {
        return db.ride(r.getRideId());
    }

    @Test
    public void joinFullRideAddsToEndOfLine() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();
        Ride after = fresh(r);
        assertEquals(Arrays.asList("carol", "dave"), after.waitlistIds());
        assertEquals(1, after.waitlistPosition("carol"));
        assertEquals(2, after.waitlistPosition("dave"));
        assertEquals(CapacityStatus.FULL, after.getCapacityStatus());
        assertEquals(2, after.riderCount()); // the waitlist doesn't take seats
    }

    @Test
    public void waitlistEligibility() {
        Ride open = ride(3, "bob");
        as("carol");
        assertEquals(JoinRequestService.NOT_FULL, joins.checkWaitlistEligibility(open));

        Ride full = ride(2, "bob");
        as("alice");
        assertEquals(JoinRequestService.OWN_RIDE, joins.checkWaitlistEligibility(full));
        as("bob");
        assertEquals(JoinRequestService.ALREADY_RIDER, joins.checkWaitlistEligibility(full));
        as("carol");
        assertNull(joins.checkWaitlistEligibility(full));

        join("carol", full).get();
        as("carol");
        Ride after = fresh(full);
        assertEquals(JoinRequestService.ALREADY_WAITLISTED, joins.checkWaitlistEligibility(after));
        assertEquals(JoinRequestService.ALREADY_WAITLISTED, joins.checkEligibility(after));

        Ride cancelled = ride(2, "bob");
        cancelled.setActivityStatus(ActivityStatus.CANCELLED);
        assertEquals(JoinRequestService.UNAVAILABLE, joins.checkWaitlistEligibility(cancelled));

        clock.advance(Duration.ofDays(3));
        assertEquals(JoinRequestService.DEPARTED, joins.checkWaitlistEligibility(ride(2, "bob")));
    }

    @Test
    public void joinRechecksInsideTransaction() {
        Ride r = ride(3, "bob"); // open: must request instead
        Results<Ride> res = join("carol", r);
        assertEquals(ErrorCode.NOT_ALLOWED, res.err().getCode());
        assertEquals(JoinRequestService.NOT_FULL, res.err().getMessage());
        assertEquals(0, fresh(r).waitlistCount());

        Ride full = ride(2, "bob");
        join("carol", full).get();
        Results<Ride> twice = join("carol", full);
        assertEquals(JoinRequestService.ALREADY_WAITLISTED, twice.err().getMessage());
        assertEquals(1, fresh(full).waitlistCount());
    }

    @Test
    public void leaveWaitlistKeepsOthersInOrder() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();
        as("carol");
        Results<Ride> res = new Results<>();
        joins.leaveWaitlist(r.getRideId(), res);
        res.get();
        assertEquals(Arrays.asList("dave"), fresh(r).waitlistIds());

        Results<Ride> again = new Results<>();
        joins.leaveWaitlist(r.getRideId(), again);
        assertEquals(JoinRequestService.NOT_ON_WAITLIST, again.err().getMessage());
    }

    @Test
    public void riderLeavingMovesFrontOfLineToPendingRequest() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();

        as("bob");
        Results<JoinRequestService.LeaveOutcome> res = new Results<>();
        joins.leaveRide(r.getRideId(), res);
        res.get();

        Ride after = fresh(r);
        assertFalse(after.hasMember("bob"));
        assertTrue(after.hasPendingRequestFrom("carol"));
        assertEquals(Arrays.asList("dave"), after.waitlistIds());
        // Pending requests don't hold seats, so the ride is Open until the organizer accepts.
        assertEquals(CapacityStatus.OPEN, after.getCapacityStatus());

        JoinRequest q = db.requests.get(after.pendingRequestIdOf("carol"));
        assertEquals(RequestStatus.PENDING, q.getStatus());
        assertEquals("alice", q.getOrganizerId());
        assertEquals(JoinRequestService.FROM_WAITLIST, q.getMessage());

        // The organizer accepts it like any other request.
        as("alice");
        Results<Ride> accepted = new Results<>();
        joins.accept(q, accepted);
        assertTrue(accepted.get().hasMember("carol"));
        assertEquals(CapacityStatus.FULL, fresh(r).getCapacityStatus());
    }

    @Test
    public void organizerLeavingHandsOverAndMovesUpForNewOrganizer() {
        Ride r = ride(2, "bob");
        join("carol", r).get();

        as("alice");
        Results<JoinRequestService.LeaveOutcome> res = new Results<>();
        joins.leaveRide(r.getRideId(), res);
        assertEquals("BOB", res.get().newOrganizerName);

        Ride after = fresh(r);
        assertEquals("bob", after.getOrganizerId());
        JoinRequest q = db.requests.get(after.pendingRequestIdOf("carol"));
        assertEquals("bob", q.getOrganizerId());
        assertEquals(0, after.waitlistCount());
    }

    @Test
    public void raisingMaxRidersMovesUpOnePerNewSeat() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();

        as("alice");
        Ride changes = fresh(r);
        changes.setMaxRiders(3);
        Results<Ride> res = new Results<>();
        rideService.editRide(r.getRideId(), changes, ActivityStatus.ON_TIME, res);
        res.get();

        Ride after = fresh(r);
        assertTrue(after.hasPendingRequestFrom("carol"));
        assertFalse(after.hasPendingRequestFrom("dave"));
        assertEquals(Arrays.asList("dave"), after.waitlistIds());
    }

    /**
     * Only seats a change actually opens are offered. After raising the maximum moved carol
     * up, editing just the note must not move dave up for the seat carol is pending on, and a
     * rider leaving moves up exactly one student (the Security Rules allow no more).
     */
    @Test
    public void onlyNewlyOpenedSeatsMoveStudentsUp() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();

        as("alice");
        Ride raise = fresh(r);
        raise.setMaxRiders(3);
        Results<Ride> raised = new Results<>();
        rideService.editRide(r.getRideId(), raise, ActivityStatus.ON_TIME, raised);
        raised.get();
        assertTrue(fresh(r).hasPendingRequestFrom("carol"));

        Ride noteOnly = fresh(r);
        noteOnly.setNote("Meet at the Tommy Trojan statue.");
        Results<Ride> edited = new Results<>();
        rideService.editRide(r.getRideId(), noteOnly, ActivityStatus.ON_TIME, edited);
        edited.get();
        Ride afterEdit = fresh(r);
        assertFalse(afterEdit.hasPendingRequestFrom("dave"));
        assertEquals(Arrays.asList("dave"), afterEdit.waitlistIds());

        as("bob");
        Results<JoinRequestService.LeaveOutcome> left = new Results<>();
        joins.leaveRide(r.getRideId(), left);
        left.get();
        Ride afterLeave = fresh(r);
        assertTrue(afterLeave.hasPendingRequestFrom("dave"));
        assertEquals(0, afterLeave.waitlistCount());
    }

    /**
     * If a moved-up student is rejected, the seat is open again but nothing moves the line.
     * The next waitlisted student can then request the open seat themselves, which takes them
     * off the line. While the ride is Full they can't skip the line that way.
     */
    @Test
    public void waitlistedStudentCanRequestASeatThatIsAlreadyOpen() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        join("dave", r).get();
        as("dave");
        Results<JoinRequest> early = new Results<>();
        joins.sendRequest(r.getRideId(), "", early);
        assertEquals(JoinRequestService.ALREADY_WAITLISTED, early.err().getMessage());

        as("bob");
        Results<JoinRequestService.LeaveOutcome> left = new Results<>();
        joins.leaveRide(r.getRideId(), left);
        left.get();
        as("alice");
        Results<Ride> rejected = new Results<>();
        joins.reject(db.requests.get(fresh(r).pendingRequestIdOf("carol")), rejected);
        rejected.get();

        Ride open = fresh(r);
        assertEquals(Arrays.asList("dave"), open.waitlistIds());
        as("dave");
        assertNull(joins.checkEligibility(open));
        Results<JoinRequest> sent = new Results<>();
        joins.sendRequest(r.getRideId(), "Seat still free?", sent);
        sent.get();
        Ride after = fresh(r);
        assertTrue(after.hasPendingRequestFrom("dave"));
        assertEquals(0, after.waitlistCount());
    }

    @Test
    public void cancellingRideClearsWaitlist() {
        Ride r = ride(2, "bob");
        join("carol", r).get();
        as("alice");
        Results<Ride> res = new Results<>();
        rideService.cancelRide(r.getRideId(), res);
        res.get();
        assertEquals(0, fresh(r).waitlistCount());
        assertTrue(db.requests.isEmpty());
    }

    @Test
    public void myWaitlistListsOnlyUpcomingActiveRides() {
        Ride soon = ride(2, "bob");
        Ride open = ride(3, "bob");
        join("carol", soon).get();
        as("carol");
        Results<List<Ride>> res = new Results<>();
        joins.getMyWaitlist(res);
        List<Ride> mine = res.get();
        assertEquals(1, mine.size());
        assertEquals(soon.getRideId(), mine.get(0).getRideId());
        assertFalse(mine.get(0).getRideId().equals(open.getRideId()));
    }
}
