package pzopt.ds;

import java.util.*;
import java.util.function.*;
/** Every drop-in of the load-time rewriter made by a copy or a sized constructor, then changed: it has to walk in the stock container's order (SnapshotChm's copy constructor did not, 2026-12-17). */
public class DsCopyOrderTest {
   static int wrong;

   static void maps(String n, Function<Map<String,Integer>,Map<String,Integer>> st, Function<Map<String,Integer>,Map<String,Integer>> us){ Random r=new Random(2); int bad=0; for(int s=0;s<2000;s++){ Map<String,Integer> m=new HashMap<>(); int k=r.nextInt(200); for(int i=0;i<k;i++) m.put("k"+r.nextInt(100000),i); var x=st.apply(m); var y=us.apply(m); int q=r.nextInt(150); for(int i=0;i<q;i++){ String z=(i%3==0?"k":"z")+r.nextInt(9999); if(i%5==0){ x.remove(z); y.remove(z);} else { x.put(z,i); y.put(z,i);} } if(!new ArrayList<>(x.keySet()).equals(new ArrayList<>(y.keySet()))||!new ArrayList<>(x.values()).equals(new ArrayList<>(y.values()))) bad++; } wrong += bad; System.out.println("DsCopyOrderTest "+n+": "+bad+" of 2000 differ"); }
 static void sets(String n, Function<Collection<String>,Collection<String>> st, Function<Collection<String>,Collection<String>> us){ Random r=new Random(3); int bad=0; for(int s=0;s<2000;s++){ List<String> m=new ArrayList<>(); int k=r.nextInt(200); for(int i=0;i<k;i++) m.add("k"+r.nextInt(100000)); var x=st.apply(m); var y=us.apply(m); for(int i=0;i<r.nextInt(50)+20;i++){ String z="k"+r.nextInt(9999); x.add(z); y.add(z); } if(!new ArrayList<>(x).equals(new ArrayList<>(y))) bad++; } wrong += bad; System.out.println("DsCopyOrderTest "+n+": "+bad+" of 2000 differ"); }
 public static void main(String[] a) { maps("chm copy",java.util.concurrent.ConcurrentHashMap::new,SnapshotChm::new); maps("chm 50",m->new java.util.concurrent.ConcurrentHashMap<>(50),m->new SnapshotChm<>(50)); maps("chm (50,0.5,64)",m->new java.util.concurrent.ConcurrentHashMap<>(50,0.5f,64),m->new SnapshotChm<>(50,0.5f,64)); maps("hashtable copy",Hashtable::new,SnapshotHashtable::new);
 maps("flat",HashMap::new,FlatHashMap::new); maps("flat 50",m->new HashMap<>(50),m->new FlatHashMap<>(50)); maps("filter",HashMap::new,FlatFilterMap::new); maps("stored",HashMap::new,FlatStoredHashMap::new); maps("stockfilter",HashMap::new,FilterHashMap::new); maps("indexed",HashMap::new,IndexedHashMap::new); maps("trace",HashMap::new,TracedHashMap::new);
 sets("flat set",HashSet::new,FlatHashSet::new); sets("clq",java.util.concurrent.ConcurrentLinkedQueue::new,RingClq::new); sets("cld",java.util.concurrent.ConcurrentLinkedDeque::new,LockedDeque::new); sets("linkedlist",LinkedList::new,RingLinkedList::new); sets("arraylist",ArrayList::new,FastArrayList::new); sets("arraylist indexed",ArrayList::new,IndexedArrayList::new); sets("arraylist gap",ArrayList::new,GapArrayList::new); 
   if (wrong != 0) throw new AssertionError(wrong + " walks in another order");
}
}
