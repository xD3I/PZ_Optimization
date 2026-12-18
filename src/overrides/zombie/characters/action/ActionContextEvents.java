package zombie.characters.action;

import java.util.HashMap;
import zombie.util.StringUtils;

public final class ActionContextEvents {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.action.ActionContextEvents");
   }

    private Event firstEvent;
    private Event eventPool;
    private volatile long pzoptLengths; // pzopt: dsActionEvents, the lengths (mod 64) of the names added since the last clear, as bits

    public synchronized void add(String name, String state) {
        if (this.contains(name, state, false)) {
            return;
        }
        Event event = this.allocEvent();
        event.name = name;
        if (pzopt.Ds.ACTION_EVENTS) this.pzoptLengths |= name == null ? -1L : 1L << name.length(); // pzopt: dsActionEvents, before a reader can meet the event
        if (pzopt.Ds.CHECK) pzopt.Ds.extra(pzopt.Ds.F_ACTION_EVENTS, 1); // pzopt: devDsCheck
        event.state = state;
        event.next = this.firstEvent;
        this.firstEvent = event;
    }

    public boolean contains(String name, String state) {
        return this.contains(name, state, true);
    }

    public boolean contains(String name, String state, boolean bAgnosticLayer) {
        if (!pzopt.Ds.ACTION_EVENTS) { // pzopt: dsActionEvents
            return this.pzoptContains(name, state, bAgnosticLayer); // pzopt
        } // pzopt
        long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_ACTION_EVENTS) : 0L; // pzopt: devDsCost
        boolean r; // pzopt
        if (pzopt.Ds.actionEventsOn() && (name == null || (this.pzoptLengths & 1L << name.length()) == 0L)) { // pzopt: names equal but for case have one length
            r = false; // pzopt
        } else { // pzopt
            r = this.pzoptContains(name, state, bAgnosticLayer); // pzopt
        } // pzopt
        if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_ACTION_EVENTS, t); // pzopt
        if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_ACTION_EVENTS, this.pzoptContains(name, state, bAgnosticLayer), r, name); // pzopt
        return r; // pzopt
    }

    private boolean pzoptContains(String name, String state, boolean bAgnosticLayer) { // pzopt: the stock walk
        Event event = this.firstEvent;
        while (event != null) {
            if (event.name.equalsIgnoreCase(name)) {
                if (state == null) {
                    return true;
                }
                if (StringUtils.equalsIgnoreCase(event.state, state)) {
                    return true;
                }
                if (bAgnosticLayer && event.state == null) {
                    return true;
                }
            }
            event = event.next;
        }
        return false;
    }

    public synchronized void clear() {
        if (this.firstEvent == null) {
            return;
        }
        Event last = this.firstEvent;
        while (last.next != null) {
            last = last.next;
        }
        last.next = this.eventPool;
        this.eventPool = this.firstEvent;
        this.firstEvent = null;
        this.pzoptLengths = 0L; // pzopt: dsActionEvents
    }

    public synchronized void clearEvent(String name) {
        Event prev = null;
        Event event = this.firstEvent;
        while (event != null) {
            Event next = event.next;
            if (event.name.equalsIgnoreCase(name)) {
                this.releaseEvent(event, prev);
            } else {
                prev = event;
            }
            event = next;
        }
    }

    private Event allocEvent() {
        if (this.eventPool == null) {
            return new Event();
        }
        Event event = this.eventPool;
        this.eventPool = event.next;
        return event;
    }

    private void releaseEvent(Event event, Event prev) {
        if (prev == null) {
            assert (event == this.firstEvent);
            this.firstEvent = event.next;
        } else {
            assert (event != this.firstEvent);
            assert (prev.next == event);
            prev.next = event.next;
        }
        event.next = this.eventPool;
        this.eventPool = event;
    }

    public void get(HashMap<String, String> events) {
        Event event = this.firstEvent;
        while (event != null) {
            if (event.state == null) {
                events.put(event.name, event.state);
            }
            event = event.next;
        }
    }

   /** pzopt: B490, no event (nearly always): no lock. */
   public void pzoptBr490_clear() {
      if (this.firstEvent != null) {
         this.pzoptStock_clear();
      }
   }

   public synchronized void pzoptStock_clear() { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B490 */
   public void pzoptBr490_clearEvent(String name) {
      if (this.firstEvent != null) {
         this.pzoptStock_clearEvent(name);
      }
   }

   public synchronized void pzoptStock_clearEvent(String name) { // pzopt
      throw new IllegalStateException();
   }


    private static final class Event {
        String state;
        String name;
        Event next;

        private Event() {
        }
    }
}

