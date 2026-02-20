package it.adrian.code.util.database;

import com.fasterxml.jackson.databind.JsonNode;
import com.mongodb.client.*;
import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.gridfs.GridFSDownloadStream;
import com.mongodb.client.gridfs.GridFSUploadStream;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.util.encryption.Encryption;
import it.adrian.code.util.json.JSON;
import it.adrian.code.util.math.MathUtil;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class Querys {

    /***
     *
     * @param username account username (unique on database)
     * @param password account password (this was hashed in database)
     * @return this function return boolean to see if registration process work correctly.
     */
    public static boolean registerUser(String username, String password, String number) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            String randomId;
            do {
                randomId = MathUtil.generateRandomId();
            } while (MathUtil.isIdAlreadyUsedInCollection(collection, randomId));
            if (uniqueUserIDCheck(username)) {
                return false;
            }
            Document userDocument = new Document().append("_id", randomId).append("username", username).append("number", number).append("hash_password", Encryption.encryptPassword(password));
            collection.insertOne(userDocument);
        }
        return true;
    }

    /***
     *
     * @param username account username (unique on database)
     * @param password account password (this was hashed and checked in database)
     * @return this function return response data about login request (example it return jwt and some errors).
     */
    public static String authJWTLogin(String username, String password) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            if (!uniqueUserIDCheck(username)) {
                return "{\"error\": \"user isn't present in database\"}";
            }
            Document userDocument = collection.find(Filters.eq("username", username)).first();
            String storedHashPassword = Objects.requireNonNull(userDocument).getString("hash_password");

            if(!userDocument.containsKey("role")){
                collection.updateOne(Filters.eq("username", username), new Document("$set", new Document("role", "user")));
            }
            String role = userDocument.getString("role");
            if(!(role.equalsIgnoreCase("staff") || role.equalsIgnoreCase("user"))){
                return "{\"error\": \"internal error, invalid role\"}";
            }
            if (Encryption.verifyPassword(password, storedHashPassword)) {
                long renewal = MathUtil.secondsUnixTimeStamp();
                long expiration = (renewal + 7000);
                String header = "{\"certificate\":\"Aphrodite\",\"type\":\"JWT\", \"version\": \"1.0\"" + ",\"delivered\": " + renewal + "}";
                String data = "{\"state\": \"success\", \"username\": \"" + username + "\", \"hash_password\": \"" + storedHashPassword + "\", \"role\": \"" + role + "\"}";
                String jwt = Base64.getEncoder().encodeToString(data.getBytes());
                String session = Encryption.signateDocument("{\"session\":\"" + jwt + "\"," + "\"renewal\": " + renewal + "," + "\"serial\": " + findUserByUsername(username).get("user_id") + "," + "\"expiration\": " + expiration + "}");
                String jsonSigned = "{\"accessToken\": \"" + Base64.getEncoder().encodeToString(session.getBytes()) + "\", \"signature\": \"" + Encryption.signateDocument(header) + "\"}";
                return "{\"authToken\": \"" + Base64.getEncoder().encodeToString(jsonSigned.getBytes()) + "\"}";
            } else {
                return "{\"error\": \"401 Unauthorized\"}";
            }
        } catch (Exception e) {
            return "{\"error\": \"500 Internal Server Error\"}";
        }
    }

    /***
     *
     * @param jwt your jwt token (basically json encoded using base64)
     * @return this function return boolean if is true your jwt token is valid else isn't valid.
     */
    public static boolean validateJWT(String jwt) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            long now = MathUtil.secondsUnixTimeStamp();
            byte[] decodedBytes = Base64.getDecoder().decode(jwt.getBytes(StandardCharsets.UTF_8));
            String decodedJwt = new String(decodedBytes, StandardCharsets.UTF_8);
            JsonNode jsonObject = JSON.parseStringToJson(decodedJwt);
            String signature = jsonObject.get("signature").asText();
            if (signature != null) {
                JsonNode signatureHeadersJson = JSON.parseStringToJson(Encryption.readSignature(signature));
                long creationTime = signatureHeadersJson.get("delivered").asLong();
                byte[] decoderJsonSigned = Base64.getDecoder().decode(jsonObject.get("accessToken").asText().getBytes(StandardCharsets.UTF_8));
                String jsonSignedEncrypt = new String(decoderJsonSigned, StandardCharsets.UTF_8);
                String jsonSignedDecoded = Encryption.readSignature(jsonSignedEncrypt);
                JsonNode sessionDataJson = JSON.parseStringToJson(jsonSignedDecoded);
                if (sessionDataJson.has("renewal") && sessionDataJson.has("expiration")) {
                    long renewal = sessionDataJson.get("renewal").asLong();
                    long expiration = sessionDataJson.get("expiration").asLong();
                    long diff = now - creationTime;
                    if (!(diff > expiration)) {
                        boolean validate = MathUtil.isTokenExpiredTime(now, renewal, expiration);
                        if (validate) {
                            String realJWT = sessionDataJson.get("session").asText();
                            byte[] decoderJwtJson = Base64.getDecoder().decode(realJWT.getBytes(StandardCharsets.UTF_8));
                            String jwtJsonDecoded = new String(decoderJwtJson, StandardCharsets.UTF_8);
                            JsonNode json = JSON.parseStringToJson(jwtJsonDecoded);
                            Document userDocument = collection.find(Filters.eq("hash_password", json.get("hash_password").asText())).first();
                            String storedUsername = Objects.requireNonNull(userDocument).getString("username");
                            if (storedUsername != null) {
                                collection.updateOne(
                                        Filters.eq("username", storedUsername),
                                        Updates.set("last_seen", MathUtil.secondsUnixTimeStamp())
                                );
                            }
                            return storedUsername != null;
                        }
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @param oldPassword account password you want changed (this was hashed and checked in database)
     * @param newPassword new account password you choose (this was hashed and updated in database after old password check)
     * @return this function was made to grant at user possibility to change his password.
     */
    public static boolean changePassword(String username, String oldPassword, String newPassword) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            if (!uniqueUserIDCheck(username)) {
                return false;
            }
            Document userDocument = collection.find(Filters.eq("username", username)).first();
            String storedHashPassword = Objects.requireNonNull(userDocument).getString("hash_password");
            if (!Encryption.verifyPassword(oldPassword, storedHashPassword)) {
                return false;
            }
            collection.updateOne(Filters.eq("username", username), new Document("$set", new Document("hash_password", Encryption.encryptPassword(newPassword))));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @return this function return boolean to see if user are existed in database.
     */
    private static boolean uniqueUserIDCheck(String username) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document query = new Document("username", username);
            FindIterable<Document> result = collection.find(query);
            return result.iterator().hasNext();
        }
    }

    /***
     *
     * @param userId this is your user id (every account have 1 id unique)
     * @return this function indicate your account data by id, it contains some information's like username, chat_id etc..
     */
    public static HashMap<String, String> findUserById(String userId) {
        final HashMap<String, String> user_information = new LinkedHashMap<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);

            Document userDocument = collection.find(new Document("_id", userId)).first();
            if (userDocument != null) {
                user_information.put("user_id", userDocument.getString("_id"));
                user_information.put("username", userDocument.getString("username"));
                user_information.put("biography", userDocument.getString("biography"));
                user_information.put("profile_pic", userDocument.getString("profile_pic"));
                return user_information;
            } else {
                return null;
            }
        }
    }

    /***
     *
     * @param userId this is your user id (every account have 1 id unique)
     * @param biography this is a biography of your profile (every profile can have 1)
     * @return this function return boolean about update profile biography process working correctly.
     */
    public static boolean updateBiography(String userId, String biography) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document query = new Document("_id", userId);
            Document userDocument = collection.find(query).first();
            if (userDocument != null) {
                Bson update = Updates.set("biography", biography.replace("%20", " "));
                Bson filter = Filters.eq("_id", userId);
                collection.updateOne(filter, update);
                return true;
            } else {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId this is your user id (every account have 1 id unique)
     * @param profile_pic this is path of your profile pic choose
     * @return this function return boolean about update profile photo process working correctly.
     */
    public static boolean updateProfilePhoto(String userId, String profile_pic) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document query = new Document("_id", userId);
            Document userDocument = collection.find(query).first();
            if (userDocument != null) {
                Bson update = Updates.set("profile_pic", profile_pic);
                Bson filter = Filters.eq("_id", userId);
                collection.updateOne(filter, update);
                return true;
            } else {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @return this function return your account data by username, it contains some information's like username, profile_photo, chat_id etc..
     */
    public static HashMap<String, String> findUserByUsername(String username) {
        final HashMap<String, String> user_information = new LinkedHashMap<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);

            Document userDocument = collection.find(new Document("username", username)).first();
            if (userDocument != null) {
                user_information.put("user_id", userDocument.getString("_id"));
                user_information.put("username", userDocument.getString("username"));
                user_information.put("biography", userDocument.getString("biography"));
                user_information.put("profile_pic", userDocument.getString("profile_pic"));
                user_information.put("phone_number", MathUtil.formatPhoneNumber(userDocument.getString("number")));
                return user_information;
            } else {
                return null;
            }
        }
    }

    /***
     *
     * @param fromID basically message id of mitten
     * @param toID basically message id destination
     * @param message this is message sent from user to user
     * @param timestamp this is an unix timestamp of message UTC
     * @return this function return boolean true when message sent.
     */
    public static boolean sendMessage(String fromID, String toID, String message, String timestamp) {
        if (isBlocked(fromID, toID)) return false;
        if (!areFriends(fromID, toID)) return false;
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            String randomId;
            do {
                randomId = MathUtil.generateRandomId();
            } while (MathUtil.isIdAlreadyUsedInCollection(collection, randomId));
            Document userDocument = new Document().append("_id", randomId).append("from", fromID).append("to", toID).append("message", message.replace("%20", " ")).append("timestamp", timestamp);
            collection.insertOne(userDocument);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param messageID this id indicate current message (every message have unique)
     * @return this function returned all data of message by id in one hashmap.
     */
    public static HashMap<String, String> getMessageByID(String messageID) {
        final HashMap<String, String> user_information = new LinkedHashMap<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);

            Document userDocument = collection.find(new Document("_id", messageID)).first();
            if (userDocument != null) {
                user_information.put("message_id", userDocument.getString("_id"));
                user_information.put("from", userDocument.getString("from"));
                user_information.put("to", userDocument.getString("to"));
                user_information.put("timestamp", userDocument.getString("timestamp"));
                return user_information;
            } else {
                return null;
            }
        }
    }

    /***
     *
     * @param userID this data are your user_id (this data is unique for every account)
     * @param chatID this data represent other account user_id (unique data)
     * @return this function returned correspondence between two users.
     */
    public static List<JsonNode> getMessagesBetweenUsers(String userID, String chatID) {
        final List<JsonNode> messages = new ArrayList<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Document query = new Document("$or",
                    Arrays.asList(
                            new Document("from", userID).append("to", chatID),
                            new Document("from", chatID).append("to", userID),
                            new Document("from", userID).append("to", userID),
                            new Document("from", chatID).append("to", chatID)
                    )
            );
            FindIterable<Document> result = collection.find(query);
            List<Document> allResults = StreamSupport.stream(result.spliterator(), false).collect(Collectors.toList());
            for (Document userDocument : allResults) {
                messages.add(JSON.parseStringToJson(userDocument.toJson()));
            }
        } catch (Exception e) {
            return null;
        }
        return messages;
    }

    /***
     *
     * @param messageID this id indicate current message (every message have unique)
     * @param newMessage this indicates new message to replace current message value
     * @return this function return boolean to change current message text successfully.
     */
    public static boolean updateMessage(String messageID, String newMessage) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Document query = new Document("_id", messageID);
            Document userDocument = collection.find(query).first();
            if (userDocument != null) {
                Bson message = Updates.set("message", newMessage.replace("%20", " "));
                Bson timestamp = Updates.set("timestamp", MathUtil.getUnixTimestampEpoch());
                Bson filter = Filters.eq("_id", messageID);
                List<Bson> updates = new LinkedList<>();
                updates.add(message);
                updates.add(timestamp);
                collection.updateMany(filter, updates);
                return true;
            } else {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param messageID this id indicate current message (every message have unique)
     * @return this function return boolean to check deletion successfully of current message.
     */
    public static boolean deleteMessage(String messageID) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Bson query = Filters.eq("_id", messageID);
            DeleteResult result = collection.deleteOne(query);
            return result.getDeletedCount() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId this is your user id (every account has a unique id)
     * @param file the file to be inserted
     * @param fileName the name of the file
     * @param contentType the content type of the file (e.g., "image/jpeg", "application/pdf")
     * @return this function return boolean of uploading media from user successfully.
     */
    public static boolean uploadMedia(String userId, File file, String fileName, String contentType) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            GridFSBucket gridFSBucket = GridFSBuckets.create(database, Config.MEDIA_COLLECTION_NAME);
            ObjectId fileId = saveFileToGridFS(gridFSBucket, file, fileName, contentType);
            String mediaId;
            do {
                mediaId = MathUtil.generateRandomId();
            } while (MathUtil.isIdAlreadyUsedInCollection(database.getCollection(Config.MEDIA_COLLECTION_NAME), mediaId));
            if (uniqueMediaIDCheck(mediaId)) {
                return false;
            }
            Document mediaDocument = new Document("_id", new ObjectId())
                    .append("user_id", userId)
                    .append("file_data_id", fileId)
                    .append("file_name", fileName)
                    .append("content_type", contentType);
            database.getCollection(Config.MEDIA_COLLECTION_NAME).insertOne(mediaDocument);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param file_data_id id of file to read.
     * @return it returned a byte array from object id of file in medias collection.
     */
    public static byte[] readFileBytesFromMediaCollection(ObjectId file_data_id) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            GridFSBucket gridFSBucket = GridFSBuckets.create(database, Config.MEDIA_COLLECTION_NAME);
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            GridFSDownloadStream downloadStream = gridFSBucket.openDownloadStream(file_data_id);
            byte[] buffer = new byte[1024];
            int bytesRead;
            while ((bytesRead = downloadStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
            downloadStream.close();
            return outputStream.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /***
     *
     * @param mediaID account username (unique on database)
     * @return this function return boolean to see if media id existed in database.
     */
    private static boolean uniqueMediaIDCheck(String mediaID) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MEDIA_COLLECTION_NAME);
            Document query = new Document("_id", mediaID);
            FindIterable<Document> result = collection.find(query);
            return result.iterator().hasNext();
        }
    }

    /***
     *
     * @param from (basically message id of mitten)
     * @param messageID (basically message id of current message)
     * @param content this field representing current reply message
     * @param timestamp this is an unix timestamp of message UTC
     * @return this function return boolean to check replies of current message was updated successful.
     */
    public static boolean replyToMessage(String from, String messageID, String content, String timestamp) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Document messageDocument = collection.find(new Document("_id", messageID)).first();
            if (messageDocument != null) {
                List<Document> replies = messageDocument.getList("replies", Document.class);
                if (replies == null) replies = new ArrayList<>();
                String replyId = MathUtil.generateRandomId();
                Document replyDocument = new Document("reply_id", replyId).append("from", from).append("content", content).append("timestamp", timestamp);
                String finalReplyId = replyId;
                while (replies.stream().anyMatch(doc -> doc.getString("reply_id").equals(finalReplyId))) {
                    replyId = MathUtil.generateRandomId();
                    replyDocument.put("reply_id", replyId);
                }
                replies.add(replyDocument);
                Bson update = Updates.set("replies", replies);
                Bson filter = Filters.eq("_id", messageID);
                collection.updateOne(filter, update);
                return true;
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    /***
     *
     * @param messageID (basically message id of current message)
     * @param replyID this is a reply id of current message (every reply has a unique id)
     * @return this function return reply content.
     */
    public static Document getReplyById(String messageID, String replyID) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Document messageDocument = collection.find(new Document("_id", messageID)).first();
            if (messageDocument != null) {
                List<Document> replies = messageDocument.getList("replies", Document.class);
                if (replies != null) {
                    return replies.stream().filter(reply -> reply.getString("reply_id").equals(replyID)).findFirst().orElse(null);
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /***
     *
     * @param messageID (basically message id of current message)
     * @return this function return all replies for message.
     */
    public static List<Document> getRepliesByMessageID(String messageID) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.MESSAGE_COLLECTION_NAME);
            Document messageDocument = collection.find(new Document("_id", messageID)).first();
            if (messageDocument != null) {
                List<Document> replies = messageDocument.getList("replies", Document.class);
                if (replies != null) {
                    return replies;
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    //GridFS Helper method to save a file in collection.
    private static ObjectId saveFileToGridFS(GridFSBucket gridFSBucket, File file, String fileName, String contentType) throws IOException {
        try (FileInputStream fileInputStream = new FileInputStream(file)) {
            GridFSUploadStream uploadStream = gridFSBucket.openUploadStream(fileName, new GridFSUploadOptions().metadata(new Document("contentType", contentType)));
            byte[] buffer = new byte[1024];
            int bytesRead;
            while ((bytesRead = fileInputStream.read(buffer)) != -1) {
                uploadStream.write(buffer, 0, bytesRead);
            }
            uploadStream.close();
            return uploadStream.getObjectId();
        }
    }

    /***
     *
     * @param userId target user id
     * @return HashMap with is_online (boolean string) and last_seen (unix timestamp string), or null if not found.
     */
    public static HashMap<String, String> getUserStatus(String userId) {
        final HashMap<String, String> status = new LinkedHashMap<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document userDocument = collection.find(Filters.eq("_id", userId)).first();
            if (userDocument == null) return null;
            Object lastSeenObj = userDocument.get("last_seen");
            if (lastSeenObj == null) {
                status.put("is_online", "false");
                status.put("last_seen", "never");
            } else {
                long lastSeen = ((Number) lastSeenObj).longValue();
                long now = MathUtil.secondsUnixTimeStamp();
                boolean isOnline = (now - lastSeen) <= Config.ONLINE_THRESHOLD_SECONDS;
                status.put("is_online", String.valueOf(isOnline));
                status.put("last_seen", String.valueOf(lastSeen));
            }
            return status;
        } catch (Exception e) {
            return null;
        }
    }

    /***
     *
     * @param userId    the user posting the story
     * @param mediaUrl  the URL of the media file (image/video)
     * @param mediaType the MIME type of the media (image/jpg, image/png, video/mp4)
     * @param caption   optional caption text (can be null)
     * @return the generated story_id on success, null on failure.
     */
    public static String createStory(String userId, String mediaUrl, String mediaType, String caption) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.STORY_COLLECTION_NAME);
            String storyId;
            do {
                storyId = MathUtil.generateRandomId();
            } while (MathUtil.isIdAlreadyUsedInCollection(collection, storyId));
            Document storyDocument = new Document()
                    .append("_id", storyId)
                    .append("user_id", userId)
                    .append("media_url", mediaUrl)
                    .append("media_type", mediaType)
                    .append("caption", caption != null ? caption : "")
                    .append("created_at", MathUtil.secondsUnixTimeStamp());
            collection.insertOne(storyDocument);
            return storyId;
        } catch (Exception e) {
            return null;
        }
    }

    /***
     *
     * @param userId the user whose active stories we want to retrieve
     * @return list of active story documents (within the last 24 hours), or empty list.
     */
    /***
     *
     * @param userId     the user whose stories to retrieve
     * @param requesterId the user requesting the stories (must be a mutual friend and not blocked)
     * @return list of active story documents (within the last 24 hours) visible to the requester.
     */
    public static List<JsonNode> getActiveStories(String userId, String requesterId) {
        final List<JsonNode> stories = new ArrayList<>();
        // Owner can always see their own stories
        if (!userId.equals(requesterId)) {
            if (isBlocked(requesterId, userId)) return stories;
            if (!areFriends(userId, requesterId)) return stories;
        }
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.STORY_COLLECTION_NAME);
            long cutoff = MathUtil.secondsUnixTimeStamp() - Config.STORY_TTL_SECONDS;
            Bson filter = Filters.and(
                    Filters.eq("user_id", userId),
                    Filters.gt("created_at", cutoff)
            );
            FindIterable<Document> result = collection.find(filter);
            for (Document doc : result) {
                stories.add(JSON.parseStringToJson(doc.toJson()));
            }
        } catch (Exception e) {
            return stories;
        }
        return stories;
    }

    /***
     *
     * @param userId the user to check
     * @return true if the user is already the caller or callee of a pending/answered call.
     */
    public static boolean isUserInActiveCall(String userId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.CALL_COLLECTION_NAME);
            Bson filter = Filters.and(
                    Filters.or(Filters.eq("from", userId), Filters.eq("to", userId)),
                    Filters.in("status", "pending", "answered")
            );
            return collection.find(filter).iterator().hasNext();
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param fromID caller user id
     * @param toID   callee user id
     * @return the generated call_id string on success, null on failure.
     */
    public static String initiateCall(String fromID, String toID) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.CALL_COLLECTION_NAME);
            String callId;
            do {
                callId = MathUtil.generateRandomId();
            } while (MathUtil.isIdAlreadyUsedInCollection(collection, callId));
            Document callDocument = new Document()
                    .append("_id", callId)
                    .append("from", fromID)
                    .append("to", toID)
                    .append("status", "pending")
                    .append("created_at", MathUtil.getUnixTimestampEpoch())
                    .append("updated_at", MathUtil.getUnixTimestampEpoch());
            collection.insertOne(callDocument);
            return callId;
        } catch (Exception e) {
            return null;
        }
    }

    /***
     *
     * @param callId  the unique call identifier
     * @param accept  true to answer, false to reject
     * @param userId  the callee's user id (must match "to" field)
     * @return true if the call state was updated successfully.
     */
    public static boolean answerCall(String callId, boolean accept, String userId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.CALL_COLLECTION_NAME);
            Document callDocument = collection.find(Filters.eq("_id", callId)).first();
            if (callDocument == null) return false;
            if (!callDocument.getString("to").equals(userId)) return false;
            if (!callDocument.getString("status").equals("pending")) return false;
            String newStatus = accept ? "answered" : "rejected";
            collection.updateOne(
                    Filters.eq("_id", callId),
                    Updates.combine(
                            Updates.set("status", newStatus),
                            Updates.set("updated_at", MathUtil.getUnixTimestampEpoch())
                    )
            );
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param callId the unique call identifier
     * @param userId the user ending the call (must be caller or callee)
     * @return true if the call was ended successfully.
     */
    public static boolean endCall(String callId, String userId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.CALL_COLLECTION_NAME);
            Document callDocument = collection.find(Filters.eq("_id", callId)).first();
            if (callDocument == null) return false;
            String from = callDocument.getString("from");
            String to = callDocument.getString("to");
            if (!userId.equals(from) && !userId.equals(to)) return false;
            collection.updateOne(
                    Filters.eq("_id", callId),
                    Updates.combine(
                            Updates.set("status", "ended"),
                            Updates.set("updated_at", MathUtil.getUnixTimestampEpoch())
                    )
            );
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param callId the unique call identifier
     * @param userId the user polling (must be caller or callee)
     * @return a HashMap with call data, or null if not found / unauthorized.
     */
    public static HashMap<String, String> getCallStatus(String callId, String userId) {
        final HashMap<String, String> callInfo = new LinkedHashMap<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.CALL_COLLECTION_NAME);
            Document callDocument = collection.find(Filters.eq("_id", callId)).first();
            if (callDocument == null) return null;
            String from = callDocument.getString("from");
            String to = callDocument.getString("to");
            if (!userId.equals(from) && !userId.equals(to)) return null;
            callInfo.put("call_id", callDocument.getString("_id"));
            callInfo.put("from", from);
            callInfo.put("to", to);
            callInfo.put("status", callDocument.getString("status"));
            callInfo.put("created_at", callDocument.getString("created_at"));
            callInfo.put("updated_at", callDocument.getString("updated_at"));
            return callInfo;
        } catch (Exception e) {
            return null;
        }
    }

    /***
     *
     * @param userId   the user adding a friend
     * @param friendId the user to add as friend
     * @return true if the friend was added successfully (false if already friends or user not found).
     */
    public static boolean addFriend(String userId, String friendId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document userDoc = collection.find(Filters.eq("_id", userId)).first();
            if (userDoc == null) return false;
            List<String> friends = userDoc.getList("friends", String.class);
            if (friends == null) friends = new ArrayList<>();
            if (friends.contains(friendId)) return false;
            friends.add(friendId);
            collection.updateOne(Filters.eq("_id", userId), Updates.set("friends", friends));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId   the user removing a friend
     * @param friendId the user to remove from friends
     * @return true if the friend was removed successfully.
     */
    public static boolean removeFriend(String userId, String friendId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            collection.updateOne(Filters.eq("_id", userId), Updates.pull("friends", friendId));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId    the user blocking someone
     * @param blockedId the user to block
     * @return true if the user was blocked successfully. Also removes them from friends if present.
     */
    public static boolean blockUser(String userId, String blockedId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document userDoc = collection.find(Filters.eq("_id", userId)).first();
            if (userDoc == null) return false;
            List<String> blocked = userDoc.getList("blocked", String.class);
            if (blocked == null) blocked = new ArrayList<>();
            if (!blocked.contains(blockedId)) {
                blocked.add(blockedId);
                collection.updateOne(Filters.eq("_id", userId), Updates.set("blocked", blocked));
            }
            // Remove from friends if present
            collection.updateOne(Filters.eq("_id", userId), Updates.pull("friends", blockedId));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId    the user unblocking someone
     * @param blockedId the user to unblock
     * @return true if the user was unblocked successfully.
     */
    public static boolean unblockUser(String userId, String blockedId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            collection.updateOne(Filters.eq("_id", userId), Updates.pull("blocked", blockedId));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userId the user whose friends list we want
     * @return list of friend user info (id, username, biography, profile_pic), or empty list.
     */
    public static List<JsonNode> getFriends(String userId) {
        final List<JsonNode> friendsList = new ArrayList<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document userDoc = collection.find(Filters.eq("_id", userId)).first();
            if (userDoc == null) return friendsList;
            List<String> friends = userDoc.getList("friends", String.class);
            if (friends == null) return friendsList;
            for (String friendId : friends) {
                HashMap<String, String> info = findUserById(friendId);
                if (info != null) {
                    friendsList.add(JSON.parseStringToJson(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(info)));
                }
            }
        } catch (Exception e) {
            return friendsList;
        }
        return friendsList;
    }

    /***
     *
     * @param userId the user whose blocked list we want
     * @return list of blocked user info (id, username, biography, profile_pic), or empty list.
     */
    public static List<JsonNode> getBlockedUsers(String userId) {
        final List<JsonNode> blockedList = new ArrayList<>();
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document userDoc = collection.find(Filters.eq("_id", userId)).first();
            if (userDoc == null) return blockedList;
            List<String> blocked = userDoc.getList("blocked", String.class);
            if (blocked == null) return blockedList;
            for (String blockedId : blocked) {
                HashMap<String, String> info = findUserById(blockedId);
                if (info != null) {
                    blockedList.add(JSON.parseStringToJson(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(info)));
                }
            }
        } catch (Exception e) {
            return blockedList;
        }
        return blockedList;
    }

    /***
     *
     * @param fromId the sender
     * @param toId   the recipient
     * @return true if toId has blocked fromId (i.e. the message should be blocked).
     */
    public static boolean isBlocked(String fromId, String toId) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document recipientDoc = collection.find(Filters.eq("_id", toId)).first();
            if (recipientDoc == null) return false;
            List<String> blocked = recipientDoc.getList("blocked", String.class);
            return blocked != null && blocked.contains(fromId);
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param userA first user id
     * @param userB second user id
     * @return true if both users have each other in their friends list (mutual friendship).
     */
    public static boolean areFriends(String userA, String userB) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            Document docA = collection.find(Filters.eq("_id", userA)).first();
            Document docB = collection.find(Filters.eq("_id", userB)).first();
            if (docA == null || docB == null) return false;
            List<String> friendsOfA = docA.getList("friends", String.class);
            List<String> friendsOfB = docB.getList("friends", String.class);
            return friendsOfA != null && friendsOfA.contains(userB)
                    && friendsOfB != null && friendsOfB.contains(userA);
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @param hashedOTP hashed OTP code to save in user document for password reset
     * @return this function return boolean about saving OTP code process working correctly.
     */
    public static boolean saveOTPCode(String username, String hashedOTP) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            if (!uniqueUserIDCheck(username)) {
                return false;
            }
            Bson update = Updates.set("otp_code", hashedOTP);
            Bson filter = Filters.eq("username", username);
            collection.updateOne(filter, update);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @param otpCode the plain OTP code provided by the user
     * @return this function verifies the OTP code and removes it from the document if valid.
     */
    public static boolean verifyAndConsumeOTP(String username, String otpCode) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            if (!uniqueUserIDCheck(username)) {
                return false;
            }
            Document userDocument = collection.find(Filters.eq("username", username)).first();
            if (userDocument == null) return false;
            String storedHashedOTP = userDocument.getString("otp_code");
            if (storedHashedOTP == null) return false;
            if (Encryption.verifyPassword(otpCode, storedHashedOTP)) {
                Bson update = Updates.unset("otp_code");
                Bson filter = Filters.eq("username", username);
                collection.updateOne(filter, update);
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @param newPassword new password to set (will be hashed before storing)
     * @return this function return boolean about resetting password process working correctly.
     */
    public static boolean resetPassword(String username, String newPassword) {
        try (MongoClient mongoClient = MongoClients.create(Config.CONNECTION_STRING)) {
            MongoDatabase database = mongoClient.getDatabase(Config.DATABASE_NAME);
            MongoCollection<Document> collection = database.getCollection(Config.USER_COLLECTION_NAME);
            if (!uniqueUserIDCheck(username)) {
                return false;
            }
            Bson update = Updates.set("hash_password", Encryption.encryptPassword(newPassword));
            Bson filter = Filters.eq("username", username);
            collection.updateOne(filter, update);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Map<String, String> parseURLQuery(String query) {
        Map<String, String> result = new HashMap<>();
        if (query != null)
            for (String param : query.split("&")) {
                String[] pair = param.split("=");
                String key;
                try {
                    key = URLDecoder.decode(pair[0], String.valueOf(StandardCharsets.UTF_8));
                    String value = (pair.length > 1) ? URLDecoder.decode(pair[1], String.valueOf(StandardCharsets.UTF_8)) : "";
                    result.put(key, value);
                } catch (UnsupportedEncodingException e) {
                    throw new RuntimeException(e);
                }
            }
        return result;
    }
}