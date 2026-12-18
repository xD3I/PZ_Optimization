package pzopt.ds;

/** Dev (pzopt.dsRewrite, variant trace): a Stack that notes which threads use it, per place it was made ({@link Traced}). */
public class TracedStack<E> extends java.util.Stack<E> {
   private final transient Traced traced = new Traced("Stack");

   public TracedStack() {
      super();
   }

   @Override
   public void copyInto(Object[] a) {
      if (this.traced != null) this.traced.note();
      super.copyInto(a);
   }

   @Override
   public void trimToSize() {
      if (this.traced != null) this.traced.note();
      super.trimToSize();
   }

   @Override
   public void ensureCapacity(int n) {
      if (this.traced != null) this.traced.note();
      super.ensureCapacity(n);
   }

   @Override
   public void setSize(int n) {
      if (this.traced != null) this.traced.note();
      super.setSize(n);
   }

   @Override
   public int capacity() {
      if (this.traced != null) this.traced.note();
      return super.capacity();
   }

   @Override
   public int size() {
      if (this.traced != null) this.traced.note();
      return super.size();
   }

   @Override
   public boolean isEmpty() {
      if (this.traced != null) this.traced.note();
      return super.isEmpty();
   }

   @Override
   public java.util.Enumeration<E> elements() {
      if (this.traced != null) this.traced.note();
      return super.elements();
   }

   @Override
   public boolean contains(Object o) {
      if (this.traced != null) this.traced.note();
      return super.contains(o);
   }

   @Override
   public int indexOf(Object o) {
      if (this.traced != null) this.traced.note();
      return super.indexOf(o);
   }

   @Override
   public int indexOf(Object o, int i) {
      if (this.traced != null) this.traced.note();
      return super.indexOf(o, i);
   }

   @Override
   public int lastIndexOf(Object o) {
      if (this.traced != null) this.traced.note();
      return super.lastIndexOf(o);
   }

   @Override
   public int lastIndexOf(Object o, int i) {
      if (this.traced != null) this.traced.note();
      return super.lastIndexOf(o, i);
   }

   @Override
   public E elementAt(int i) {
      if (this.traced != null) this.traced.note();
      return super.elementAt(i);
   }

   @Override
   public E firstElement() {
      if (this.traced != null) this.traced.note();
      return super.firstElement();
   }

   @Override
   public E lastElement() {
      if (this.traced != null) this.traced.note();
      return super.lastElement();
   }

   @Override
   public void setElementAt(E e, int i) {
      if (this.traced != null) this.traced.note();
      super.setElementAt(e, i);
   }

   @Override
   public void removeElementAt(int i) {
      if (this.traced != null) this.traced.note();
      super.removeElementAt(i);
   }

   @Override
   public void insertElementAt(E e, int i) {
      if (this.traced != null) this.traced.note();
      super.insertElementAt(e, i);
   }

   @Override
   public void addElement(E e) {
      if (this.traced != null) this.traced.note();
      super.addElement(e);
   }

   @Override
   public boolean removeElement(Object o) {
      if (this.traced != null) this.traced.note();
      return super.removeElement(o);
   }

   @Override
   public void removeAllElements() {
      if (this.traced != null) this.traced.note();
      super.removeAllElements();
   }

   @Override
   public Object clone() {
      if (this.traced != null) this.traced.note();
      return super.clone();
   }

   @Override
   public Object[] toArray() {
      if (this.traced != null) this.traced.note();
      return super.toArray();
   }

   @Override
   public <T> T[] toArray(T[] a) {
      if (this.traced != null) this.traced.note();
      return super.toArray(a);
   }

   @Override
   public E get(int i) {
      if (this.traced != null) this.traced.note();
      return super.get(i);
   }

   @Override
   public E set(int i, E e) {
      if (this.traced != null) this.traced.note();
      return super.set(i, e);
   }

   @Override
   public boolean add(E e) {
      if (this.traced != null) this.traced.note();
      return super.add(e);
   }

   @Override
   public boolean remove(Object o) {
      if (this.traced != null) this.traced.note();
      return super.remove(o);
   }

   @Override
   public void add(int i, E e) {
      if (this.traced != null) this.traced.note();
      super.add(i, e);
   }

   @Override
   public E remove(int i) {
      if (this.traced != null) this.traced.note();
      return super.remove(i);
   }

   @Override
   public void clear() {
      if (this.traced != null) this.traced.note();
      super.clear();
   }

   @Override
   public boolean containsAll(java.util.Collection<?> c) {
      if (this.traced != null) this.traced.note();
      return super.containsAll(c);
   }

   @Override
   public boolean addAll(java.util.Collection<? extends E> c) {
      if (this.traced != null) this.traced.note();
      return super.addAll(c);
   }

   @Override
   public boolean removeAll(java.util.Collection<?> c) {
      if (this.traced != null) this.traced.note();
      return super.removeAll(c);
   }

   @Override
   public boolean retainAll(java.util.Collection<?> c) {
      if (this.traced != null) this.traced.note();
      return super.retainAll(c);
   }

   @Override
   public boolean removeIf(java.util.function.Predicate<? super E> p) {
      if (this.traced != null) this.traced.note();
      return super.removeIf(p);
   }

   @Override
   public boolean addAll(int i, java.util.Collection<? extends E> c) {
      if (this.traced != null) this.traced.note();
      return super.addAll(i, c);
   }

   @Override
   public java.util.List<E> subList(int i, int j) {
      if (this.traced != null) this.traced.note();
      return super.subList(i, j);
   }

   @Override
   public java.util.ListIterator<E> listIterator(int i) {
      if (this.traced != null) this.traced.note();
      return super.listIterator(i);
   }

   @Override
   public java.util.ListIterator<E> listIterator() {
      if (this.traced != null) this.traced.note();
      return super.listIterator();
   }

   @Override
   public java.util.Iterator<E> iterator() {
      if (this.traced != null) this.traced.note();
      return super.iterator();
   }

   @Override
   public void forEach(java.util.function.Consumer<? super E> f) {
      if (this.traced != null) this.traced.note();
      super.forEach(f);
   }

   @Override
   public void replaceAll(java.util.function.UnaryOperator<E> f) {
      if (this.traced != null) this.traced.note();
      super.replaceAll(f);
   }

   @Override
   public void sort(java.util.Comparator<? super E> c) {
      if (this.traced != null) this.traced.note();
      super.sort(c);
   }

   @Override
   public E push(E e) {
      if (this.traced != null) this.traced.note();
      return super.push(e);
   }

   @Override
   public E pop() {
      if (this.traced != null) this.traced.note();
      return super.pop();
   }

   @Override
   public E peek() {
      if (this.traced != null) this.traced.note();
      return super.peek();
   }

   @Override
   public boolean empty() {
      if (this.traced != null) this.traced.note();
      return super.empty();
   }

   @Override
   public int search(Object o) {
      if (this.traced != null) this.traced.note();
      return super.search(o);
   }
}
