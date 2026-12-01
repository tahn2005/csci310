package com.team23.trojanrideshare.ui.ride;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.Visibility.GONE;
import static androidx.test.espresso.matcher.ViewMatchers.Visibility.VISIBLE;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static com.team23.trojanrideshare.testutil.UiActions.nestedScrollTo;
import static com.team23.trojanrideshare.testutil.UiActions.waitFor;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.team23.trojanrideshare.R;
import com.team23.trojanrideshare.domain.JoinRequest;
import com.team23.trojanrideshare.domain.Ride;
import com.team23.trojanrideshare.domain.User;
import com.team23.trojanrideshare.service.JoinRequestService;
import com.team23.trojanrideshare.testutil.TestBackend;
import com.team23.trojanrideshare.ui.AppContainer;
import com.team23.trojanrideshare.ui.MainActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Black-box tests for the ride waitlist (Project 2.5). A Full ride offers Join Waitlist; when a
 * rider leaves, the student at the front of the line gets a pending request the organizer can
 * accept. Runs on an emulator against a fresh test database.
 */
@RunWith(AndroidJUnit4.class)
public class WaitlistFlowTest {

    private static final String TITLE = "Airport run";
    private static final String ALEX = "alex.test@usc.edu";
    private static final String BAILEY = "bailey.test@usc.edu";
    private static final String CASEY = "casey.test@usc.edu";

    private AppContainer app;
    private ActivityScenario<MainActivity> scenario;
    private Ride ride;

    /** Alex organizes a 2-seat ride and accepts Bailey, so it's Full. */
    @Before
    public void fullRide() {
        app = TestBackend.install();
        TestBackend.signUp(app, "Alex Rivera", ALEX, "1000000001");
        ride = TestBackend.postRide(app, TITLE, TestBackend.USC, TestBackend.LAX,
                LocalDate.now().plusDays(7).atTime(10, 0), 2);
        TestBackend.signUp(app, "Bailey Chen", BAILEY, "1000000002");
        JoinRequest q = TestBackend.<JoinRequest>await(cb -> app.joins.sendRequest(ride.getRideId(), "", cb));
        TestBackend.logIn(app, ALEX);
        TestBackend.<Ride>await(cb -> app.joins.accept(q, cb));
    }

    @After
    public void close() {
        if (scenario != null) scenario.close();
    }

    /** Opens the ride from Search, showing Full rides too. */
    private void openFromSearch() {
        scenario = ActivityScenario.launch(MainActivity.class);
        waitFor(withId(R.id.chipSeats), matches(isDisplayed()));
        onView(withId(R.id.chipSeats)).perform(scrollTo(), click()); // "Available seats only" off
        waitFor(withText(TITLE), matches(isDisplayed()));
        onView(withText(TITLE)).perform(click());
        waitFor(withId(R.id.capacityChip), matches(isDisplayed()));
    }

    private void openFromMyRides() {
        scenario = ActivityScenario.launch(MainActivity.class);
        waitFor(withId(R.id.bottomNav), matches(isDisplayed()));
        onView(withId(R.id.nav_my_rides)).perform(click());
        waitFor(withText(TITLE), matches(isDisplayed()));
        onView(withText(TITLE)).perform(click());
        waitFor(withId(R.id.capacityChip), matches(isDisplayed()));
    }

    /** A Full ride offers Join Waitlist; a rider leaving moves the student up to a pending request. */
    @Test
    public void joiningWaitlistThenSeatOpensGivesPendingRequest() {
        User casey = TestBackend.signUp(app, "Casey Diaz", CASEY, "1000000003");
        openFromSearch();
        onView(withId(R.id.capacityChip)).check(matches(withText("Full – 2 of 2 riders")));
        onView(withId(R.id.requestJoin)).check(matches(withEffectiveVisibility(GONE)));

        onView(withId(R.id.joinWaitlist)).perform(nestedScrollTo(), click());
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click()); // "Join Waitlist"
        waitFor(withId(R.id.leaveWaitlist), matches(withEffectiveVisibility(VISIBLE)));
        onView(withId(R.id.waitlistSummary)).check(matches(withText(containsString("You're #1."))));
        assertEquals(Arrays.asList(casey.getUid()), TestBackend.<Ride>await(
                cb -> app.rides.getRide(ride.getRideId(), cb)).waitlistIds());
        scenario.close();

        // Bailey leaves; the freed seat goes to Casey as a pending request.
        TestBackend.logIn(app, BAILEY);
        TestBackend.<JoinRequestService.LeaveOutcome>await(cb -> app.joins.leaveRide(ride.getRideId(), cb));

        TestBackend.logIn(app, CASEY);
        openFromSearch();
        waitFor(withId(R.id.cancelRequest), matches(withEffectiveVisibility(VISIBLE)));
        onView(withId(R.id.leaveWaitlist)).check(matches(withEffectiveVisibility(GONE)));
        onView(withId(R.id.waitlistSection)).check(matches(withEffectiveVisibility(GONE)));
        scenario.close();

        // Alex sees Casey's request, marked as moved up, and accepts it like any other.
        TestBackend.logIn(app, ALEX);
        openFromMyRides();
        waitFor(withText(containsString(JoinRequestService.FROM_WAITLIST)),
                matches(withEffectiveVisibility(VISIBLE)));
        onView(withText("Accept")).perform(nestedScrollTo(), click());
        waitFor(withId(R.id.capacityChip), matches(withText("Full – 2 of 2 riders")));
        Ride saved = TestBackend.await(cb -> app.rides.getRide(ride.getRideId(), cb));
        assertTrue(saved.hasMember(casey.getUid()));
    }

    /** The organizer sees the line in order; leaving the waitlist removes you from it. */
    @Test
    public void organizerSeesLineInOrderAndStudentCanLeaveIt() {
        TestBackend.signUp(app, "Casey Diaz", CASEY, "1000000003");
        TestBackend.<Ride>await(cb -> app.joins.joinWaitlist(ride.getRideId(), cb));
        TestBackend.signUp(app, "Dana Evans", "dana.test@usc.edu", "1000000004");
        TestBackend.<Ride>await(cb -> app.joins.joinWaitlist(ride.getRideId(), cb));

        TestBackend.logIn(app, ALEX);
        openFromMyRides();
        onView(withId(R.id.waitlistHeader)).perform(nestedScrollTo());
        onView(withId(R.id.waitlistHeader)).check(matches(withText("Waitlist (2)")));
        onView(withText("#1  Casey Diaz")).check(matches(withEffectiveVisibility(VISIBLE)));
        onView(withText("#2  Dana Evans")).check(matches(withEffectiveVisibility(VISIBLE)));
        scenario.close();

        TestBackend.logIn(app, CASEY);
        openFromSearch();
        onView(withId(R.id.leaveWaitlist)).perform(nestedScrollTo(), click());
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click()); // "Leave Waitlist"
        waitFor(withId(R.id.joinWaitlist), matches(withEffectiveVisibility(VISIBLE)));
        onView(withId(R.id.waitlistSummary)).check(matches(withText("1 student is waiting for a seat.")));
    }

    /**
     * If the student moved up is rejected, the seat stays open. The next student on the
     * waitlist sees Request to Join and can ask for it, which takes them off the waitlist.
     */
    @Test
    public void nextInLineCanRequestASeatThatIsAlreadyOpen() {
        User casey = TestBackend.signUp(app, "Casey Diaz", CASEY, "1000000003");
        TestBackend.<Ride>await(cb -> app.joins.joinWaitlist(ride.getRideId(), cb));
        TestBackend.signUp(app, "Dana Evans", "dana.test@usc.edu", "1000000004");
        TestBackend.<Ride>await(cb -> app.joins.joinWaitlist(ride.getRideId(), cb));
        TestBackend.logIn(app, BAILEY);
        TestBackend.<JoinRequestService.LeaveOutcome>await(cb -> app.joins.leaveRide(ride.getRideId(), cb));
        TestBackend.logIn(app, ALEX);
        List<JoinRequest> pending = TestBackend.await(cb -> app.joins.getPending(ride.getRideId(), cb));
        assertEquals(casey.getUid(), pending.get(0).getRequesterId());
        TestBackend.<Ride>await(cb -> app.joins.reject(pending.get(0), cb));

        TestBackend.logIn(app, "dana.test@usc.edu");
        openFromSearch();
        onView(withId(R.id.capacityChip)).check(matches(withText("Open – 1 of 2 riders")));
        onView(withId(R.id.leaveWaitlist)).check(matches(withEffectiveVisibility(VISIBLE)));
        onView(withId(R.id.requestJoin)).perform(nestedScrollTo(), click());
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click()); // "Send"
        waitFor(withId(R.id.cancelRequest), matches(withEffectiveVisibility(VISIBLE)));
        onView(withId(R.id.leaveWaitlist)).check(matches(withEffectiveVisibility(GONE)));
        assertEquals(0, TestBackend.<Ride>await(cb -> app.rides.getRide(ride.getRideId(), cb)).waitlistCount());
    }
}
