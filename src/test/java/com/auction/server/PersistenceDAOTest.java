package com.auction.server;

import com.auction.server.dao.AuctionDAO;
import com.auction.server.dao.BidDAO;
import com.auction.server.dao.ItemDAO;
import com.auction.server.dao.UserDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.auction.Auction;
import com.auction.server.model.auction.AuctionStatus;
import com.auction.server.model.auction.BidTransaction;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.item.GloveItem;
import com.auction.server.model.item.Item;
import com.auction.server.model.item.ItemFactory;
import com.auction.server.model.item.KnifeItem;
import com.auction.server.model.item.PistolItem;
import com.auction.server.model.item.RifleItem;
import com.auction.server.service.AuctionManager;
import com.auction.server.service.AuctionPersistenceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

public class PersistenceDAOTest {

    private ItemDAO itemDAO;
    private AuctionDAO auctionDAO;
    private BidDAO bidDAO;

    @BeforeEach
    void setUp() throws Exception {
        DBConnection.resetInstance();
        DBConnection db = DBConnection.getInstance("jdbc:sqlite::memory:");
        Connection conn = db.getConnection();

        insertTestUser(conn, "seller-1", "seller_one", "SELLER");
        insertTestUser(conn, "bidder-1", "bidder_one", "BIDDER");
        insertTestUser(conn, "bidder-2", "bidder_two", "BIDDER");

        itemDAO = new ItemDAO();
        auctionDAO = new AuctionDAO();
        bidDAO = new BidDAO();
    }

    @AfterEach
    void tearDown() {
        AuctionManager.getInstance().clearAll();
        DBConnection.resetInstance();
    }

    private void insertTestUser(Connection conn, String id, String username, String role) throws Exception {
        String sql = "INSERT INTO users (id, username, password_hash, role, balance) VALUES (?, ?, 'hash123', ?, 10000000)";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, id);
            pstmt.setString(2, username);
            pstmt.setString(3, role);
            pstmt.executeUpdate();
        }
    }

    @Test
    void testItemDAOCrudAndCs2Polymorphism() {
        Item rifle = ItemFactory.createItem(ItemFactory.ItemType.RIFLE,
                "item-1", "AK-47 | Asiimov", "Độ hao mòn: Field-Tested (FT)", 3_500_000, Map.of());
        Item knife = ItemFactory.createItem(ItemFactory.ItemType.KNIFE,
                "item-2", "★ Karambit | Doppler", "Độ hao mòn: Factory New (FN)", 45_000_000,
                Map.of("patternIndex", 412));
        Item glove = ItemFactory.createItem(ItemFactory.ItemType.GLOVE,
                "item-3", "★ Sport Gloves | Vice", "Độ hao mòn: Minimal Wear (MW)", 70_000_000, Map.of());
        Item pistol = ItemFactory.createItem(ItemFactory.ItemType.PISTOL,
                "item-4", "USP-S | Kill Confirmed", "Độ hao mòn: Minimal Wear (MW)", 4_000_000, Map.of());

        assertTrue(itemDAO.saveItem(rifle, "seller-1"));
        assertTrue(itemDAO.saveItem(knife, "seller-1"));
        assertTrue(itemDAO.saveItem(glove, "seller-1"));
        assertTrue(itemDAO.saveItem(pistol, "seller-1"));

        Optional<Item> foundRifle = itemDAO.findById("item-1");
        assertTrue(foundRifle.isPresent());
        assertInstanceOf(RifleItem.class, foundRifle.get());
        assertEquals("AK-47 | Asiimov", foundRifle.get().getTitle());

        assertInstanceOf(KnifeItem.class, itemDAO.findById("item-2").orElseThrow());
        assertInstanceOf(GloveItem.class, itemDAO.findById("item-3").orElseThrow());
        assertInstanceOf(PistolItem.class, itemDAO.findById("item-4").orElseThrow());
        assertEquals(4, itemDAO.findBySellerId("seller-1").size());
    }

    @Test
    void testAuctionDAOCrudAndUpdates() {
        Item item = ItemFactory.createItem(ItemFactory.ItemType.RIFLE,
                "item-10", "M4A4 | Howl", "Factory New", 20_000_000, Map.of());
        assertTrue(itemDAO.saveItem(item, "seller-1"));

        String startTime = "2026-11-23T20:00:00";
        String endTime = "2026-11-23T21:00:00";
        assertTrue(auctionDAO.createAuction(
                "auc-1", "item-10", "seller-1", 500_000, 20_000_000, "OPEN", startTime, endTime));

        AuctionDAO.AuctionRecord record = auctionDAO.findById("auc-1").orElseThrow();
        assertEquals("OPEN", record.status());
        assertEquals(20_000_000, record.currentPrice());
        assertEquals(1, auctionDAO.findBySellerId("seller-1").size());

        assertTrue(auctionDAO.updateStatus("auc-1", "RUNNING"));
        assertTrue(auctionDAO.updateHighestBid("auc-1", 21_000_000, "bidder-1", "bidder_one"));
        assertTrue(auctionDAO.updateEndTime("auc-1", "2026-11-23T21:01:00"));

        AuctionDAO.AuctionRecord updated = auctionDAO.findById("auc-1").orElseThrow();
        assertEquals("RUNNING", updated.status());
        assertEquals(21_000_000, updated.currentPrice());
        assertEquals("bidder-1", updated.currentWinnerId());
        assertEquals("bidder_one", updated.currentWinnerUsername());
        assertEquals("2026-11-23T21:01:00", updated.endTime());

        assertTrue(auctionDAO.deleteById("auc-1"));
        assertTrue(auctionDAO.findById("auc-1").isEmpty());
    }

    @Test
    void testBidDAOChronologicalHistory() {
        Item item = ItemFactory.createItem(ItemFactory.ItemType.PISTOL,
                "item-20", "USP-S | Kill Confirmed", "Minimal Wear", 5_000_000, Map.of());
        assertTrue(itemDAO.saveItem(item, "seller-1"));
        assertTrue(auctionDAO.createAuction(
                "auc-2", "item-20", "seller-1", 200_000, 5_000_000, "RUNNING",
                "2026-11-23T20:00:00", "2026-11-23T22:00:00"));

        LocalDateTime base = LocalDateTime.of(2026, 11, 23, 20, 5, 0);
        BidTransaction bid1 = new BidTransaction(
                "bid-1", "auc-2", "bidder-1", "bidder_one", 5_200_000, base);
        BidTransaction bid2 = new BidTransaction(
                "bid-2", "auc-2", "bidder-2", "bidder_two", 6_000_000, base.plusSeconds(10));

        assertTrue(bidDAO.saveBid(bid1));
        assertTrue(bidDAO.saveBid(bid2));

        List<BidTransaction> history = bidDAO.findChronologicalByAuctionId("auc-2");
        assertEquals(2, history.size());
        assertEquals("bid-1", history.get(0).getId());
        assertEquals(6_000_000, history.get(1).getAmount());
        assertEquals("bidder_two", history.get(1).getBidderUsername());
    }

    @Test
    void testUserSaveDoesNotCascadeDeleteItemsAuctionsAndBids() {
        UserDAO userDAO = new UserDAO();
        Item item = ItemFactory.createItem(ItemFactory.ItemType.RIFLE,
                "item-keep", "AWP | Dragon Lore", "FN", 50_000_000, Map.of());
        assertTrue(itemDAO.saveItem(item, "seller-1"));
        assertTrue(auctionDAO.createAuction(
                "auc-keep", "item-keep", "seller-1", 1_000_000, 50_000_000, "RUNNING",
                "2026-11-27T08:00:00", "2026-11-27T20:00:00"));
        assertTrue(bidDAO.saveBid(new BidTransaction(
                "bid-keep", "auc-keep", "bidder-1", "bidder_one", 52_000_000, LocalDateTime.now())));

        Bidder updatedBidder = new Bidder("bidder-1", "bidder_one", "newHash", "b1@example.com", 95_000_000);
        assertTrue(userDAO.save(updatedBidder));

        assertTrue(itemDAO.findById("item-keep").isPresent());
        assertTrue(auctionDAO.findById("auc-keep").isPresent());
        assertEquals(1, bidDAO.findChronologicalByAuctionId("auc-keep").size());
    }

    @Test
    void testLegacyMigrationAndFullServerRestartRecovery(@TempDir Path tempDir) throws Exception {
        Path legacyDbFile = tempDir.resolve("legacy-auction.db");
        DBConnection legacyDb = DBConnection.getInstance("jdbc:sqlite:" + legacyDbFile);
        UserDAO legacyUsers = new UserDAO(legacyDb);
        Bidder sellerAccount = new Bidder("u-seller", "manh_seller", "hashA", "m@example.com", 20_000_000);
        Bidder bidderAccount = new Bidder("u-bidder", "nam_bidder", "hashB", "n@example.com", 80_000_000);
        assertTrue(legacyUsers.create(sellerAccount));
        assertTrue(legacyUsers.create(bidderAccount));
        DBConnection.resetInstance();

        Path persistentDbFile = tempDir.resolve("persistent-auction.db");
        DBConnection persistentDb = DBConnection.getInstance("jdbc:sqlite:" + persistentDbFile);
        persistentDb.importFromSqliteFile(legacyDbFile);

        UserDAO users = new UserDAO(persistentDb);
        assertTrue(users.findByUsername("manh_seller").isPresent());
        assertTrue(users.findByUsername("nam_bidder").isPresent());

        AuctionManager manager = AuctionManager.getInstance();
        manager.clearAll();
        ConcurrentHashMap<String, Bidder> activeBidders = new ConcurrentHashMap<>();
        AuctionPersistenceService.getInstance().initializeAndLoad(manager, activeBidders);

        Item skin = ItemFactory.createItem(ItemFactory.ItemType.KNIFE,
                "item-persist", "★ Karambit | Lore", "MW", 30_000_000, Map.of());
        Auction liveAuction = new Auction(
                "auc-persist", skin, sellerAccount.getId(), 1_000_000,
                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(45));
        liveAuction.startAuction();
        manager.registerAuction(liveAuction);
        AuctionPersistenceService.getInstance().persistCreatedAuction(liveAuction);

        manager.placeBid("auc-persist", bidderAccount, 35_000_000);

        manager.clearAll();
        DBConnection.resetInstance();

        DBConnection.getInstance("jdbc:sqlite:" + persistentDbFile);
        ConcurrentHashMap<String, Bidder> restartedBidders = new ConcurrentHashMap<>();
        int loaded = AuctionPersistenceService.getInstance().initializeAndLoad(manager, restartedBidders);

        assertEquals(1, loaded);
        assertEquals(2, new UserDAO().findAll().size());
        Auction restored = manager.getAuctionOrThrow("auc-persist");
        assertEquals(AuctionStatus.RUNNING, restored.getStatus());
        assertEquals(35_000_000, restored.getCurrentHighestBid());
        assertEquals("u-bidder", restored.getCurrentWinnerId());
        assertEquals(1, restored.getBidHistory().size());
    }

    @Test
    void testCloudDatabaseConfigNormalizationAndPropertiesFile(@TempDir Path tempDir) throws Exception {
        DBConnection.DatabaseConfig neon = DBConnection.normalizeConfig(
                "postgresql://neondb_owner:my%40secret@ep-cool-123.ap-southeast-1.aws.neon.tech/neondb?sslmode=require",
                null, null);
        assertEquals(DBConnection.Dialect.POSTGRESQL, neon.dialect());
        assertTrue(neon.isCloudDatabase());
        assertEquals("jdbc:postgresql://ep-cool-123.ap-southeast-1.aws.neon.tech:5432/neondb?sslmode=require",
                neon.jdbcUrl());
        assertEquals("neondb_owner", neon.username());
        assertEquals("my@secret", neon.password());

        DBConnection.DatabaseConfig tidb = DBConnection.normalizeConfig(
                "mysql://tidb_user:tidb_pass@gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/test?sslMode=VERIFY_IDENTITY",
                null, null);
        assertEquals(DBConnection.Dialect.MYSQL, tidb.dialect());
        assertTrue(tidb.isCloudDatabase());
        assertEquals("jdbc:mysql://gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/test?sslMode=VERIFY_IDENTITY",
                tidb.jdbcUrl());
        assertEquals("tidb_user", tidb.username());
        assertEquals("tidb_pass", tidb.password());

        Path props = tempDir.resolve("db.properties");
        Files.writeString(props,
                "db.url=jdbc:postgresql://db.example.supabase.co:5432/postgres?sslmode=require\n"
                        + "db.user=postgres\n"
                        + "db.password=super_secret_123\n");
        DBConnection.DatabaseConfig fromFile = DBConnection.readConfigFile(props);
        assertNotNull(fromFile);
        assertEquals(DBConnection.Dialect.POSTGRESQL, fromFile.dialect());
        assertEquals("postgres", fromFile.username());
        assertEquals("super_secret_123", fromFile.password());
    }
}
