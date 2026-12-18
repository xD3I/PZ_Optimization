package zombie.asset;

import java.util.ArrayList;
import zombie.asset.AssetManager.AssetParams;

public abstract class Asset {
   protected final AssetManager assetManager;
   private final AssetPath path;
   private int refCount;
   final Asset.PRIVATE priv = new Asset.PRIVATE();
   protected boolean isDefered;

   protected Asset(AssetPath path, AssetManager manager) {
      this.refCount = 0;
      this.path = path;
      this.assetManager = manager;
   }

   public abstract AssetType getType();

   public Asset.State getState() {
      return this.priv.currentState;
   }

   public boolean isEmpty() {
      return this.priv.currentState == Asset.State.EMPTY;
   }

   public boolean isReady() {
      return this.priv.currentState == Asset.State.READY || this.isDefered;
   }

   public boolean isFailure() {
      return this.priv.currentState == Asset.State.FAILURE;
   }

   public void onCreated(Asset.State state) {
      this.priv.onCreated(state);
   }

   public int getRefCount() {
      return this.refCount;
   }

   public Asset.ObserverCallback getObserverCb() {
      if (this.priv.cb == null) {
         this.priv.cb = new Asset.ObserverCallback();
      }

      return this.priv.cb;
   }

   public AssetPath getPath() {
      return this.path;
   }

   public AssetManager getAssetManager() {
      return this.assetManager;
   }

   protected void onBeforeReady() {
   }

   protected void onBeforeEmpty() {
   }

   public void addDependency(Asset dependentAsset) {
      this.priv.addDependency(dependentAsset);
   }

   public void removeDependency(Asset dependentAsset) {
      this.priv.removeDependency(dependentAsset);
   }

   int addRef() {
      return ++this.refCount;
   }

   int rmRef() {
      return --this.refCount;
   }

   public void setAssetParams(AssetParams params) {
   }

   public static final class ObserverCallback extends ArrayList<AssetStateObserver> {
      public void invoke(Asset.State oldState, Asset.State newState, Asset asset) {
         int n = this.size();

         for (int i = 0; i < n; i++) {
            this.get(i).onStateChanged(oldState, newState, asset);
         }
      }
   }

   final class PRIVATE implements AssetStateObserver {
      Asset.State currentState = Asset.State.EMPTY;
      Asset.State desiredState = Asset.State.EMPTY;
      int emptyDepCount = 1;
      int failedDepCount;
      Asset.ObserverCallback cb;
      AssetTask task;

      void onCreated(Asset.State state) {
         assert this.emptyDepCount == 1;
         assert this.failedDepCount == 0;
         this.currentState = state;
         this.desiredState = Asset.State.READY;
         this.failedDepCount = state == Asset.State.FAILURE ? 1 : 0;
         this.emptyDepCount = 0;
      }

      void addDependency(Asset dependentAsset) {
         assert this.desiredState != Asset.State.EMPTY;
         dependentAsset.getObserverCb().add(this);
         if (dependentAsset.isEmpty()) {
            this.emptyDepCount++;
         }

         if (dependentAsset.isFailure()) {
            this.failedDepCount++;
         }

         this.checkState();
      }

      void removeDependency(Asset dependentAsset) {
         dependentAsset.getObserverCb().remove(this);
         if (dependentAsset.isEmpty()) {
            assert this.emptyDepCount > 0;
            this.emptyDepCount--;
         }

         if (dependentAsset.isFailure()) {
            assert this.failedDepCount > 0;
            this.failedDepCount--;
         }

         this.checkState();
      }

      public void onStateChanged(Asset.State oldState, Asset.State newState, Asset asset) {
         assert oldState != newState;
         assert this.currentState != Asset.State.EMPTY || this.desiredState != Asset.State.EMPTY;
         if (oldState == Asset.State.EMPTY) {
            assert this.emptyDepCount > 0;
            this.emptyDepCount--;
         }

         if (oldState == Asset.State.FAILURE) {
            assert this.failedDepCount > 0;
            this.failedDepCount--;
         }

         if (newState == Asset.State.EMPTY) {
            this.emptyDepCount++;
         }

         if (newState == Asset.State.FAILURE) {
            this.failedDepCount++;
         }

         this.checkState();
      }

      void onLoadingSucceeded() {
         assert this.currentState != Asset.State.READY;
         assert this.emptyDepCount == 1;
         this.emptyDepCount--;
         this.task = null;
         this.checkState();
      }

      void onLoadingFailed() {
         assert this.currentState != Asset.State.READY;
         assert this.emptyDepCount == 1;
         this.failedDepCount++;
         this.emptyDepCount--;
         this.task = null;
         this.checkState();
      }

      void pzoptBr302k_onCreated(Asset.State state) { // pzopt: B302, the stock method + the two answers
         this.currentState = state;
         Asset.this.pzoptBr302State(state);
         this.desiredState = Asset.State.READY;
         this.failedDepCount = state == Asset.State.FAILURE ? 1 : 0;
         this.emptyDepCount = 0;
      }

      void pzoptBr302k_checkState() { // pzopt: B302, the stock method + the two answers at each write of the state
         Asset.State oldState = this.currentState;
         if (this.failedDepCount > 0 && this.currentState != Asset.State.FAILURE) {
            this.currentState = Asset.State.FAILURE;
            Asset.this.pzoptBr302State(Asset.State.FAILURE);
            Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
            if (this.cb != null) {
               this.cb.invoke(oldState, this.currentState, Asset.this);
            }
         }

         if (this.failedDepCount == 0) {
            if (this.emptyDepCount == 0 && this.currentState != Asset.State.READY && this.desiredState != Asset.State.EMPTY) {
               Asset.this.onBeforeReady();
               this.currentState = Asset.State.READY;
               Asset.this.pzoptBr302State(Asset.State.READY);
               Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
               if (this.cb != null) {
                  this.cb.invoke(oldState, this.currentState, Asset.this);
               }
            }

            if (this.emptyDepCount > 0 && this.currentState != Asset.State.EMPTY) {
               Asset.this.onBeforeEmpty();
               this.currentState = Asset.State.EMPTY;
               Asset.this.pzoptBr302State(Asset.State.EMPTY);
               Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
               if (this.cb != null) {
                  this.cb.invoke(oldState, this.currentState, Asset.this);
               }
            }
         }
      }

      void checkState() {
         Asset.State oldState = this.currentState;
         if (this.failedDepCount > 0 && this.currentState != Asset.State.FAILURE) {
            this.currentState = Asset.State.FAILURE;
            Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
            if (this.cb != null) {
               this.cb.invoke(oldState, this.currentState, Asset.this);
            }
         }

         if (this.failedDepCount == 0) {
            if (this.emptyDepCount == 0 && this.currentState != Asset.State.READY && this.desiredState != Asset.State.EMPTY) {
               Asset.this.onBeforeReady();
               this.currentState = Asset.State.READY;
               Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
               if (this.cb != null) {
                  this.cb.invoke(oldState, this.currentState, Asset.this);
               }
            }

            if (this.emptyDepCount > 0 && this.currentState != Asset.State.EMPTY) {
               Asset.this.onBeforeEmpty();
               this.currentState = Asset.State.EMPTY;
               Asset.this.getAssetManager().onStateChanged(oldState, this.currentState, Asset.this);
               if (this.cb != null) {
                  this.cb.invoke(oldState, this.currentState, Asset.this);
               }
            }
         }
      }
   }

   public enum State {
      EMPTY,
      READY,
      FAILURE;
   }

   /** pzopt: B302, what isReady / isFailure ask, kept beside every write of PRIVATE.currentState: one field, as the game's, so no thread sees half a change. 0 empty, 1 ready, 2 failed. */
   byte pzoptBr302State; // pzopt

   private void pzoptBr302State(Asset.State state) { // pzopt
      this.pzoptBr302State = (byte)(state == Asset.State.READY ? 1 : state == Asset.State.FAILURE ? 2 : 0);
   }

   private boolean pzoptBr302p_isReady() { // pzopt: B302
      return this.pzoptBr302State == 1 | this.isDefered;
   }

   private boolean pzoptBr302p_isFailure() { // pzopt: B302
      return this.pzoptBr302State == 2;
   }

}
